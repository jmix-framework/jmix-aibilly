package io.jmix.aibilly.billing;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.ApiUsageRecord;
import io.jmix.aibilly.entity.BillingSettings;
import io.jmix.aibilly.proxy.ProxyConcurrencyLimiter;
import io.jmix.appsettings.AppSettings;
import io.jmix.core.DataManager;
import io.jmix.core.security.SystemAuthenticator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The proxy end to end over real HTTP: a client calls this app's {@code /v1/**} on a random
 * port, the app forwards to a stub upstream (a JDK {@link HttpServer} speaking just enough of
 * the OpenAI/Anthropic protocols), and the test checks what each side saw — headers, body
 * rewrites, unbuffered streaming, the usage row, quota and concurrency 429s, upstream
 * cancellation on client disconnect, and the loop guard.
 * <p>
 * The stub behaviour is picked per request with an {@code X-Stub-Mode} header, which the proxy
 * forwards like any client header.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
// Its own context (real port, billing enabled): evict it afterwards so the cached contexts of the
// suite fit the test JVM's heap.
@DirtiesContext
@org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
class BillingProxyIntegrationTest {

    private static final String UPSTREAM_KEY = "upstream-secret";
    private static final HttpServer STUB;
    private static final Map<String, StubCall> CALLS = new ConcurrentHashMap<>();
    private static volatile CountDownLatch releaseStream = new CountDownLatch(0);

    /** What the stub received for one request, keyed by the client's X-Call-Id. */
    record StubCall(String authorization, String apiKeyHeader, String body, AtomicBoolean cancelled,
                    CountDownLatch done, String path, com.sun.net.httpserver.Headers headers) {
    }

    static {
        try {
            STUB = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        STUB.setExecutor(Executors.newCachedThreadPool());
        STUB.createContext("/", BillingProxyIntegrationTest::stub);
        STUB.start();
    }

    @DynamicPropertySource
    static void billingProperties(DynamicPropertyRegistry registry) {
        registry.add("jmix.aibilly.enabled", () -> "true");
        registry.add("jmix.aibilly.upstream.base-url", () -> "http://127.0.0.1:" + STUB.getAddress().getPort());
        registry.add("jmix.aibilly.upstream.api-key", () -> UPSTREAM_KEY);
        registry.add("jmix.aibilly.upstream.request-timeout", () -> "20s");
        registry.add("jmix.aibilly.secret-key", () -> "test-secret-key");
    }

    @AfterAll
    static void stopStub() {
        STUB.stop(0);
    }

    @LocalServerPort
    int port;
    @Autowired
    DataManager dataManager;
    @Autowired
    SystemAuthenticator systemAuthenticator;
    @Autowired
    AppSettings appSettings;
    @Autowired
    ProxyConcurrencyLimiter concurrencyLimiter;
    @Autowired
    io.jmix.aibilly.service.ApiTokenService apiTokenService;

    BillingTestData data;
    String alice;
    String bob;
    String aliceToken;
    String bobToken;
    final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @BeforeEach
    void setUp() {
        data = new BillingTestData(dataManager, systemAuthenticator, appSettings);
        alice = "alice-" + UUID.randomUUID();
        bob = "bob-" + UUID.randomUUID();
        aliceToken = BillingTestData.newPlainToken();
        bobToken = BillingTestData.newPlainToken();
        data.token(alice, "alice cli", aliceToken);
        data.token(bob, "bob cli", bobToken);
        CALLS.clear();
    }

    @AfterEach
    void tearDown() {
        releaseStream.countDown();
        await(() -> concurrencyLimiter.inFlight() == 0, 15_000);
        data.cleanUp(alice, bob);
        systemAuthenticator.runWithSystem(() -> {
            BillingSettings settings = appSettings.load(BillingSettings.class);
            settings.setMaxOutputTokens(16384L);
            settings.setLoopGuardEnabled(true);
            settings.setMaxConcurrentPerSubject(1);
            settings.setMaxConcurrentGlobal(2);
            appSettings.save(settings);
        });
    }

    // ---------------------------------------------------------------- the stub upstream

    private static void stub(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String callId = String.valueOf(exchange.getRequestHeaders().getFirst("X-Call-Id"));
        StubCall call = new StubCall(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")),
                String.valueOf(exchange.getRequestHeaders().getFirst("x-api-key")), body,
                new AtomicBoolean(), new CountDownLatch(1), exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders());
        if (exchange.getRequestURI().getPath().endsWith("/v1/models")) {
            respond(exchange, 200, "application/json",
                    "{\"object\":\"list\",\"data\":[{\"id\":\"local-coder\",\"object\":\"model\"}]}");
            call.done().countDown();
            return;
        }
        CALLS.put(callId, call);
        String mode = String.valueOf(exchange.getRequestHeaders().getFirst("X-Stub-Mode"));
        try {
            switch (mode) {
                case "plain" -> respond(exchange, 200, "application/json", """
                        {"id":"c1","object":"chat.completion","model":"local-coder",\
                        "choices":[{"index":0,"message":{"role":"assistant","content":"hi"},"finish_reason":"stop"}],\
                        "usage":{"prompt_tokens":21,"completion_tokens":4,"total_tokens":25}}""");
                case "plain-pii" -> respond(exchange, 200, "application/json", """
                        {"id":"c9","object":"chat.completion","model":"real-model",\
                        "choices":[{"index":0,"message":{"role":"assistant","content":"Write to john.doe@example.com"}}],\
                        "usage":{"prompt_tokens":5,"completion_tokens":5,"total_tokens":10}}""");
                case "error" -> respond(exchange, 400, "application/json",
                        "{\"error\":{\"message\":\"context length exceeded\",\"type\":\"invalid_request_error\"}}");
                case "models" -> respond(exchange, 200, "application/json",
                        "{\"object\":\"list\",\"data\":[{\"id\":\"local-coder\",\"object\":\"model\"}]}");
                case "stream" -> streamOpenAi(exchange, call, false);
                case "slow-stream" -> streamOpenAi(exchange, call, true);
                case "anthropic" -> streamAnthropic(exchange);
                case "endless" -> streamEndless(exchange, call, "x".repeat(0));
                case "loop" -> streamEndless(exchange, call, "The service retries the request and logs the failure, "
                        + "then re-reads the configuration and starts over with the same parameters. ");
                default -> respond(exchange, 500, "text/plain", "unknown stub mode " + mode);
            }
        } finally {
            call.done().countDown();
        }
    }

    private static void respond(HttpExchange exchange, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", type);
        exchange.getResponseHeaders().add("X-Upstream", "stub");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String chunk(String content) {
        return "data: {\"id\":\"c2\",\"object\":\"chat.completion.chunk\",\"created\":1700000000,\"model\":\"local-coder\","
                + "\"choices\":[{\"index\":0,\"delta\":{\"content\":\"" + content + "\"}}]}\n\n";
    }

    private static void streamOpenAi(HttpExchange exchange, StubCall call, boolean waitForRelease) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(chunk("Hel").getBytes(StandardCharsets.UTF_8));
            out.flush();
            if (waitForRelease) {
                // Hold the rest back until the test has seen the first chunk at the client:
                // proves the proxy relays without buffering the stream.
                await(() -> releaseStream.getCount() == 0, 10_000);
            }
            out.write(chunk("lo").getBytes(StandardCharsets.UTF_8));
            out.write(("data: {\"id\":\"c2\",\"object\":\"chat.completion.chunk\",\"model\":\"local-coder\",\"choices\":[],"
                    + "\"usage\":{\"prompt_tokens\":30,\"completion_tokens\":2,\"total_tokens\":32}}\n\n"
                    + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            call.cancelled().set(true);
        }
    }

    private static void streamAnthropic(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write("""
                    event: message_start
                    data: {"type":"message_start","message":{"id":"m1","model":"local-claude","usage":{"input_tokens":40,"output_tokens":1}}}

                    event: content_block_delta
                    data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"ok"}}

                    event: message_delta
                    data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":9}}

                    event: message_stop
                    data: {"type":"message_stop"}

                    """.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Streams forever (a token every few ms) until the connection breaks — i.e. until cancelled. */
    private static void streamEndless(HttpExchange exchange, StubCall call, String passage) {
        try {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            long deadline = System.currentTimeMillis() + 15_000;
            int i = 0;
            while (System.currentTimeMillis() < deadline) {
                String piece = passage.isEmpty()
                        ? "tok" + (i++) + " "
                        : passage.substring((i * 9) % passage.length(), Math.min(passage.length(), (i * 9) % passage.length() + 9));
                if (!passage.isEmpty()) {
                    i++;
                }
                out.write(chunk(piece).getBytes(StandardCharsets.UTF_8));
                out.flush();
                Thread.sleep(2);
            }
            out.close();
        } catch (IOException e) {
            call.cancelled().set(true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            exchange.close();
        }
    }

    // ---------------------------------------------------------------- client helpers

    private HttpRequest.Builder post(String path, String token, String mode, String callId, String body) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .header("X-Stub-Mode", mode)
                .header("X-Call-Id", callId)
                .POST(HttpRequest.BodyPublishers.ofString(body));
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private List<ApiUsageRecord> awaitUsage(String username, int count) {
        await(() -> data.usageOf(username).size() >= count, 10_000);
        return data.usageOf(username);
    }

    private static void await(BooleanSupplier condition, long millis) {
        long deadline = System.currentTimeMillis() + millis;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("condition not met within " + millis + " ms");
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Opens a raw streaming request on a socket, so the test can drop the connection mid-stream. */
    private Socket openStream(String token, String mode, String callId) throws IOException {
        String body = "{\"model\":\"local-coder\",\"stream\":true,\"messages\":[{\"role\":\"user\",\"content\":\"go\"}]}";
        Socket socket = new Socket("localhost", port);
        socket.setSoTimeout(15_000);
        socket.getOutputStream().write(("POST /v1/chat/completions HTTP/1.1\r\n"
                + "Host: localhost:" + port + "\r\n"
                + "Authorization: Bearer " + token + "\r\n"
                + "Content-Type: application/json\r\n"
                + "X-Stub-Mode: " + mode + "\r\n"
                + "X-Call-Id: " + callId + "\r\n"
                + "Content-Length: " + body.getBytes(StandardCharsets.UTF_8).length + "\r\n"
                + "\r\n" + body).getBytes(StandardCharsets.UTF_8));
        socket.getOutputStream().flush();
        return socket;
    }

    private static String readUntil(InputStream in, String marker) throws IOException {
        StringBuilder seen = new StringBuilder();
        int b;
        while ((b = in.read()) >= 0) {
            seen.append((char) b);
            if (seen.indexOf(marker) >= 0) {
                return seen.toString();
            }
        }
        return seen.toString();
    }

    // ---------------------------------------------------------------- tests

    @Test
    void nonStreamedRequestIsForwardedWithTheUpstreamKeyAndMetered() throws Exception {
        HttpResponse<String> response = send(post("/v1/chat/completions", aliceToken, "plain", "p1",
                "{\"model\":\"local-coder\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}").build());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"content\":\"hi\"").contains("\"prompt_tokens\":21");
        assertThat(response.headers().firstValue("X-Upstream")).hasValue("stub");
        StubCall call = CALLS.get("p1");
        assertThat(call.authorization()).isEqualTo("Bearer " + UPSTREAM_KEY);
        assertThat(call.body()).contains("\"max_tokens\":16384"); // clamp: none sent -> cap set

        ApiUsageRecord row = awaitUsage(alice, 1).getFirst();
        assertThat(row.getPromptTokens()).isEqualTo(21);
        assertThat(row.getCompletionTokens()).isEqualTo(4);
        assertThat(row.getUsageReported()).isTrue();
        assertThat(row.getStatusCode()).isEqualTo(200);
        assertThat(row.getModel()).isEqualTo("local-coder");
        assertThat(row.getEndpoint()).isEqualTo("/v1/chat/completions");
        assertThat(row.getStreamed()).isFalse();
        assertThat(row.getMaxTokensClamped()).isTrue();
        assertThat(row.getLoopAborted()).isFalse();
    }

    @Test
    void requestWithinTheCapIsNotClamped() throws Exception {
        send(post("/v1/chat/completions", aliceToken, "plain", "p2",
                "{\"model\":\"m\",\"max_tokens\":256,\"messages\":[]}").build());

        assertThat(CALLS.get("p2").body()).isEqualTo("{\"model\":\"m\",\"max_tokens\":256,\"messages\":[]}");
        assertThat(awaitUsage(alice, 1).getFirst().getMaxTokensClamped()).isFalse();
    }

    @Test
    void streamIsRelayedUnbufferedWithIncludeUsageInjected() throws Exception {
        releaseStream = new CountDownLatch(1);
        try (Socket socket = openStream(aliceToken, "slow-stream", "s1")) {
            InputStream in = socket.getInputStream();
            String head = readUntil(in, "\"Hel\"");
            // the first chunk arrived while the upstream still holds the rest back
            assertThat(head).startsWith("HTTP/1.1 200").containsIgnoringCase("text/event-stream");
            releaseStream.countDown();
            String rest = readUntil(in, "[DONE]");
            assertThat(rest).contains("\"lo\"").contains("\"prompt_tokens\":30");
        }
        assertThat(CALLS.get("s1").body()).contains("\"stream_options\":{\"include_usage\":true}");

        ApiUsageRecord row = awaitUsage(alice, 1).getFirst();
        assertThat(row.getStreamed()).isTrue();
        assertThat(row.getPromptTokens()).isEqualTo(30);
        assertThat(row.getCompletionTokens()).isEqualTo(2);
        assertThat(row.getClientCancelled()).isFalse();
    }

    @Test
    void anthropicMessagesAcceptXApiKeyAndAreMetered() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/messages"))
                .header("x-api-key", aliceToken)
                .header("anthropic-version", "2023-06-01")
                .header("Content-Type", "application/json")
                .header("X-Stub-Mode", "anthropic")
                .header("X-Call-Id", "a1")
                .POST(HttpRequest.BodyPublishers.ofString("{\"model\":\"c\",\"max_tokens\":100,\"stream\":true,\"messages\":[]}"))
                .build());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("message_stop");
        StubCall call = CALLS.get("a1");
        assertThat(call.apiKeyHeader()).isEqualTo(UPSTREAM_KEY);
        assertThat(call.authorization()).isEqualTo("Bearer " + UPSTREAM_KEY);
        ApiUsageRecord row = awaitUsage(alice, 1).getFirst();
        assertThat(row.getPromptTokens()).isEqualTo(40);
        assertThat(row.getCompletionTokens()).isEqualTo(9);
        assertThat(row.getEndpoint()).isEqualTo("/v1/messages");
    }

    @Test
    void upstreamErrorsPassThroughFaithfully() throws Exception {
        HttpResponse<String> response = send(post("/v1/chat/completions", aliceToken, "error", "e1", "{}").build());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).isEqualTo("{\"error\":{\"message\":\"context length exceeded\",\"type\":\"invalid_request_error\"}}");
        assertThat(awaitUsage(alice, 1).getFirst().getStatusCode()).isEqualTo(400);
    }

    @Test
    void modelsAreListedButNotMetered() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/models"))
                .header("Authorization", "Bearer " + aliceToken).header("X-Stub-Mode", "models").GET().build());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("local-coder");
        Thread.sleep(200);
        assertThat(data.usageOf(alice)).isEmpty();
    }

    @Test
    void badTokensAndUnknownPathsAreRejectedWithoutReachingTheUpstream() throws Exception {
        HttpResponse<String> noToken = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/chat/completions"))
                .header("X-Call-Id", "x1").POST(HttpRequest.BodyPublishers.ofString("{}")).build());
        assertThat(noToken.statusCode()).isEqualTo(401);
        assertThat(noToken.body()).contains("\"code\":\"invalid_api_key\"");

        HttpResponse<String> forged = send(post("/v1/chat/completions", BillingTestData.newPlainToken(), "plain", "x2", "{}").build());
        assertThat(forged.statusCode()).isEqualTo(401);

        HttpResponse<String> unknown = send(post("/v1/embeddings", aliceToken, "plain", "x3", "{}").build());
        assertThat(unknown.statusCode()).isEqualTo(404);
        assertThat(unknown.body()).contains("\"type\":\"error\"");

        HttpResponse<String> wrongMethod = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/chat/completions"))
                .header("Authorization", "Bearer " + aliceToken).GET().build());
        assertThat(wrongMethod.statusCode()).isEqualTo(405);

        assertThat(CALLS).isEmpty();
    }

    @Test
    void applicationTokensAreMeteredToTheApplicationAndDeactivationRejectsThem() throws Exception {
        io.jmix.aibilly.entity.BillingApplication app = data.application("it-" + UUID.randomUUID().toString().substring(0, 8), null, null);
        try {
            String plain = systemAuthenticator.withSystem(() ->
                    apiTokenService.issueForApplication(app.getId(), "ci", null)).plainToken();

            HttpResponse<String> ok = send(post("/v1/chat/completions", plain, "plain", "app1", "{\"model\":\"m\"}").build());
            assertThat(ok.statusCode()).isEqualTo(200);
            await(() -> data.usageOfApplication(app).size() == 1, 10_000);
            ApiUsageRecord row = data.usageOfApplication(app).getFirst();
            assertThat(row.getUsername()).isNull();
            assertThat(row.getPromptTokens()).isEqualTo(21);

            data.setActive(app, false);
            HttpResponse<String> rejected = send(post("/v1/chat/completions", plain, "plain", "app2", "{}").build());
            assertThat(rejected.statusCode()).isEqualTo(401);
            assertThat(CALLS).doesNotContainKey("app2");
        } finally {
            data.cleanUpApplications(app);
        }
    }

    @Test
    void applicationRequestsAreAttributedToTheEndUserFromHeaderThenBody() throws Exception {
        io.jmix.aibilly.entity.BillingApplication app = data.application("eu-" + UUID.randomUUID().toString().substring(0, 8), null, null);
        try {
            String plain = systemAuthenticator.withSystem(() ->
                    apiTokenService.issueForApplication(app.getId(), "ci", null)).plainToken();

            // the header wins over the body and is not forwarded upstream
            HttpResponse<String> byHeader = send(post("/v1/chat/completions", plain, "plain", "eu1",
                    "{\"model\":\"m\",\"user\":\"from-body\"}")
                    .header("X-Aibilly-End-User", "  alice@example.com  ").build());
            assertThat(byHeader.statusCode()).isEqualTo(200);
            assertThat(CALLS.get("eu1").headers().containsKey("X-Aibilly-End-User")).isFalse();
            assertThat(CALLS.get("eu1").body()).contains("from-body");
            await(() -> data.usageOfApplication(app).size() == 1, 10_000);

            // OpenAI body field "user", capped at 255 characters
            send(post("/v1/chat/completions", plain, "plain", "eu2",
                    "{\"model\":\"m\",\"user\":\"" + "b".repeat(300) + "\"}").build());
            await(() -> data.usageOfApplication(app).size() == 2, 10_000);

            // Anthropic metadata.user_id
            send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/messages"))
                    .header("x-api-key", plain)
                    .header("anthropic-version", "2023-06-01")
                    .header("Content-Type", "application/json")
                    .header("X-Stub-Mode", "anthropic")
                    .header("X-Call-Id", "eu3")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"model\":\"c\",\"max_tokens\":100,\"stream\":true,"
                            + "\"metadata\":{\"user_id\":\"carol\"},\"messages\":[]}"))
                    .build());
            await(() -> data.usageOfApplication(app).size() == 3, 10_000);

            // nothing named: no end user
            send(post("/v1/chat/completions", plain, "plain", "eu4", "{\"model\":\"m\"}").build());
            await(() -> data.usageOfApplication(app).size() == 4, 10_000);

            assertThat(data.usageOfApplication(app)).extracting(ApiUsageRecord::getEndUser)
                    .containsExactlyInAnyOrder("alice@example.com", "b".repeat(255), "carol", null);
            // the end user never becomes a metric tag
            assertThat(meterRegistry.getMeters()).allSatisfy(meter -> assertThat(meter.getId().getTags())
                    .noneMatch(tag -> tag.getValue().contains("alice@example.com") || tag.getValue().contains("carol")));
        } finally {
            data.cleanUpApplications(app);
        }
    }

    @Test
    void personalTokensIgnoreEndUserAttribution() throws Exception {
        HttpResponse<String> response = send(post("/v1/chat/completions", aliceToken, "plain", "eu5",
                "{\"model\":\"m\",\"user\":\"someone-else\"}")
                .header("X-Aibilly-End-User", "someone-else").build());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(CALLS.get("eu5").headers().containsKey("X-Aibilly-End-User")).isFalse();
        ApiUsageRecord row = awaitUsage(alice, 1).getFirst();
        assertThat(row.getEndUser()).isNull();
        assertThat(row.getUsername()).isEqualTo(alice);
    }

    @Test
    void exhaustedApplicationQuotaIsRefusedWith429() throws Exception {
        io.jmix.aibilly.entity.BillingApplication app = data.application("q-" + UUID.randomUUID().toString().substring(0, 8), 10L, null);
        try {
            var issued = systemAuthenticator.withSystem(() -> apiTokenService.issueForApplication(app.getId(), "ci", null));
            data.applicationUsage(app, issued.token(), java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC), "m", 6, 4);

            HttpResponse<String> response = send(post("/v1/chat/completions", issued.plainToken(), "plain", "aq1", "{}").build());

            assertThat(response.statusCode()).isEqualTo(429);
            assertThat(response.body()).contains("\"code\":\"insufficient_quota\"").contains("Application monthly token quota");
            assertThat(CALLS).doesNotContainKey("aq1");
        } finally {
            data.cleanUpApplications(app);
        }
    }

    @Test
    void exhaustedQuotaIsRefusedWith429() throws Exception {
        ApiToken token = systemAuthenticator.withSystem(() -> dataManager.load(ApiToken.class)
                .query("select t from aibilly_ApiToken t where t.username = :u").parameter("u", alice).one());
        data.quotaOverride(alice, 100);
        data.usage(token, java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC), 60, 40);

        HttpResponse<String> response = send(post("/v1/chat/completions", aliceToken, "plain", "q1", "{}").build());

        assertThat(response.statusCode()).isEqualTo(429);
        assertThat(response.body()).contains("\"code\":\"insufficient_quota\"");
        assertThat(CALLS).doesNotContainKey("q1");
        assertThat(awaitUsage(alice, 2)).anySatisfy(r -> assertThat(r.getStatusCode()).isEqualTo(429));
    }

    @Test
    void concurrencyLimitsAnswer429AndAnAbortedStreamReleasesItsSlotAndCancelsTheUpstream() throws Exception {
        Socket first = openStream(aliceToken, "endless", "c1");
        readUntil(first.getInputStream(), "tok3");

        // the same user again: per-user limit (1)
        HttpResponse<String> second = send(post("/v1/chat/completions", aliceToken, "plain", "c2", "{}").build());
        assertThat(second.statusCode()).isEqualTo(429);
        assertThat(second.headers().firstValue("Retry-After")).hasValue("5");
        assertThat(second.body()).contains("\"type\":\"rate_limit_exceeded\"").contains("per user");
        assertThat(CALLS).doesNotContainKey("c2");

        // a second user fits (global limit 2); a third request overall does not
        Socket bobs = openStream(bobToken, "endless", "c3");
        readUntil(bobs.getInputStream(), "tok3");
        String carol = "carol-" + UUID.randomUUID();
        String carolToken = BillingTestData.newPlainToken();
        data.token(carol, "carol", carolToken);
        try {
            HttpResponse<String> third = send(post("/v1/chat/completions", carolToken, "plain", "c4", "{}").build());
            assertThat(third.statusCode()).isEqualTo(429);
            assertThat(third.body()).contains("across all users");
        } finally {
            bobs.close();
            data.cleanUp(carol);
        }

        // the client goes away mid-stream: upstream cancelled, slot released, row marked
        first.close();
        StubCall upstream = CALLS.get("c1");
        assertThat(upstream.done().await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(upstream.cancelled()).isTrue();
        await(() -> concurrencyLimiter.inFlight(alice) == 0, 5000);
        ApiUsageRecord aborted = awaitUsage(alice, 2).stream()
                .filter(r -> r.getStatusCode() == 200).findFirst().orElseThrow();
        assertThat(aborted.getClientCancelled()).isTrue();
        assertThat(aborted.getCompletionTokens()).isPositive(); // estimated from the deltas seen

        HttpResponse<String> again = send(post("/v1/chat/completions", aliceToken, "plain", "c5", "{}").build());
        assertThat(again.statusCode()).isEqualTo(200);
        // usage rows are written after the response; let them land before tearDown removes the tokens
        awaitUsage(alice, 3);
        awaitUsage(bob, 1);
    }

    @Test
    void loopingStreamIsCutWithALengthFinishAndTheUpstreamCancelled() throws Exception {
        String sse;
        try (Socket socket = openStream(aliceToken, "loop", "l1")) {
            sse = readUntil(socket.getInputStream(), "data: [DONE]");
        }
        assertThat(sse).contains("\"finish_reason\":\"length\"").endsWith("data: [DONE]");

        StubCall upstream = CALLS.get("l1");
        assertThat(upstream.done().await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(upstream.cancelled()).isTrue();
        ApiUsageRecord row = awaitUsage(alice, 1).getFirst();
        assertThat(row.getLoopAborted()).isTrue();
        assertThat(row.getClientCancelled()).isFalse();
        await(() -> concurrencyLimiter.inFlight(alice) == 0, 5000);
    }

    @Test
    void loopGuardCanBeSwitchedOff() throws Exception {
        systemAuthenticator.runWithSystem(() -> {
            BillingSettings settings = appSettings.load(BillingSettings.class);
            settings.setLoopGuardEnabled(false);
            settings.setMaxOutputTokens(0L);
            appSettings.save(settings);
        });
        try (Socket socket = openStream(aliceToken, "loop", "l2")) {
            String seen = readUntil(socket.getInputStream(), "configuration and starts over".repeat(1));
            for (int i = 0; i < 30; i++) {
                seen = readUntil(socket.getInputStream(), "starts over");
            }
            assertThat(seen).doesNotContain("finish_reason");
        }
        assertThat(CALLS.get("l2").body()).doesNotContain("max_tokens");
        await(() -> concurrencyLimiter.inFlight(alice) == 0, 10_000);
    }

    // ---------------------------------------------------------------- multi-upstream gateway

    @Autowired
    io.jmix.aibilly.service.gateway.SecretCipher secretCipher;
    @Autowired
    io.micrometer.core.instrument.MeterRegistry meterRegistry;

    /** An external provider on the same stub, under the {@code /ext} prefix, with its own secret header. */
    private io.jmix.aibilly.entity.UpstreamProvider externalProvider(String code, boolean responseFilter,
                                                                         java.math.BigDecimal budget) {
        return systemAuthenticator.withSystem(() -> {
            var provider = dataManager.create(io.jmix.aibilly.entity.UpstreamProvider.class);
            provider.setName("External " + code);
            provider.setCode(code);
            provider.setBaseUrl("http://127.0.0.1:" + STUB.getAddress().getPort() + "/ext");
            provider.setAuthScheme(io.jmix.aibilly.entity.UpstreamAuthScheme.CUSTOM_HEADER);
            provider.setAuthHeaderName("X-Ext-Key");
            provider.setSecretCiphertext(secretCipher.encrypt("ext-secret-" + code));
            provider.setExternal(true);
            provider.setResponseFilterEnabled(responseFilter);
            provider.setMonthlyBudget(budget);
            provider.setPromptPricePerMillion(new java.math.BigDecimal("1000"));
            provider.setCompletionPricePerMillion(new java.math.BigDecimal("1000"));
            return dataManager.save(provider);
        });
    }

    private io.jmix.aibilly.entity.ModelRoute route(String exposed, io.jmix.aibilly.entity.UpstreamProvider provider,
                                                        String upstreamModel) {
        return systemAuthenticator.withSystem(() -> {
            var route = dataManager.create(io.jmix.aibilly.entity.ModelRoute.class);
            route.setExposedModel(exposed);
            route.setUpstream(provider);
            route.setUpstreamModel(upstreamModel);
            return dataManager.save(route);
        });
    }

    private void grant(String username, io.jmix.aibilly.entity.UpstreamProvider provider, boolean denied,
                       Long tokenQuota) {
        systemAuthenticator.runWithSystem(() -> {
            var access = dataManager.create(io.jmix.aibilly.entity.UpstreamAccess.class);
            access.setUsername(username);
            access.setUpstream(provider);
            access.setDenied(denied);
            access.setMonthlyTokenQuota(tokenQuota);
            dataManager.save(access);
        });
    }

    private void removeGateway(io.jmix.aibilly.entity.UpstreamProvider provider) {
        // a finished request holds its slot until its usage row is written: wait for that row
        await(() -> concurrencyLimiter.inFlight() == 0, 15_000);
        systemAuthenticator.runWithSystem(() -> {
            for (Class<?> type : List.of(ApiUsageRecord.class, io.jmix.aibilly.entity.UpstreamAccess.class,
                    io.jmix.aibilly.entity.ModelRoute.class)) {
                dataManager.remove(dataManager.load(type)
                        .query("select e from aibilly_" + type.getSimpleName() + " e where e.upstream.id = :p")
                        .parameter("p", provider.getId()).list().toArray());
            }
            dataManager.load(io.jmix.aibilly.entity.UpstreamProvider.class).id(provider.getId()).optional()
                    .ifPresent(dataManager::remove);
        });
    }

    private void seedUpstreamUsage(String username, io.jmix.aibilly.entity.UpstreamProvider provider,
                                   long tokens, String cost) {
        ApiToken token = systemAuthenticator.withSystem(() -> dataManager.load(ApiToken.class)
                .query("select t from aibilly_ApiToken t where t.username = :u").parameter("u", username).one());
        systemAuthenticator.runWithSystem(() -> {
            ApiUsageRecord row = dataManager.create(ApiUsageRecord.class);
            row.setToken(token);
            row.setUsername(username);
            row.setUpstream(provider);
            row.setRequestedAt(java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC));
            row.setEndpoint("/v1/chat/completions");
            row.setPromptTokens(tokens);
            row.setCompletionTokens(0L);
            row.setCost(new java.math.BigDecimal(cost));
            row.setStatusCode(200);
            dataManager.save(row);
        });
    }

    @Test
    void routesToTheGrantedExternalUpstreamWithItsAuthAndModelName() throws Exception {
        var ext = externalProvider("ext-a", false, null);
        try {
            route("cloud-coder", ext, "real-model");
            grant(alice, ext, false, null);

            HttpResponse<String> response = send(post("/v1/chat/completions", aliceToken, "plain", "g1",
                    "{\"model\":\"cloud-coder\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}").build());

            assertThat(response.statusCode()).isEqualTo(200);
            StubCall call = CALLS.get("g1");
            assertThat(call.path()).isEqualTo("/ext/v1/chat/completions");
            assertThat(call.headers().getFirst("X-Ext-Key")).isEqualTo("ext-secret-ext-a");
            assertThat(call.authorization()).isEqualTo("null"); // neither the caller's token nor the local key
            assertThat(call.body()).contains("\"model\":\"real-model\"");
            ApiUsageRecord row = awaitUsage(alice, 1).getFirst();
            assertThat(row.getModel()).isEqualTo("cloud-coder");
            assertThat(row.getCost()).isEqualByComparingTo("0.0250"); // 25 tokens at 1000 per 1M (provider price)

            // /v1/models lists the explicit route for the granted user, the catch-all's models too
            HttpResponse<String> models = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/models"))
                    .header("Authorization", "Bearer " + aliceToken).GET().build());
            assertThat(models.body()).contains("\"cloud-coder\"").contains("local-coder");
            HttpResponse<String> bobsModels = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/models"))
                    .header("Authorization", "Bearer " + bobToken).GET().build());
            assertThat(bobsModels.body()).doesNotContain("cloud-coder");
        } finally {
            removeGateway(ext);
        }
    }

    @Test
    void externalUpstreamWithoutAGrantAndExplicitDenialsAreRefused() throws Exception {
        var ext = externalProvider("ext-b", false, null);
        try {
            route("cloud-b", ext, "real-model");

            HttpResponse<String> ungranted = send(post("/v1/chat/completions", bobToken, "plain", "d1",
                    "{\"model\":\"cloud-b\"}").build());
            assertThat(ungranted.statusCode()).isEqualTo(403);
            assertThat(ungranted.body()).contains("\"code\":\"model_access_denied\"");

            grant(alice, ext, true, null);
            HttpResponse<String> denied = send(post("/v1/chat/completions", aliceToken, "plain", "d2",
                    "{\"model\":\"cloud-b\"}").build());
            assertThat(denied.statusCode()).isEqualTo(403);
            assertThat(CALLS).doesNotContainKeys("d1", "d2");
        } finally {
            removeGateway(ext);
        }
    }

    @Test
    void perUpstreamQuotaAndGlobalBudgetEachAnswer429() throws Exception {
        var quotaProvider = externalProvider("ext-q", false, null);
        var budgetProvider = externalProvider("ext-bud", false, new java.math.BigDecimal("1.00"));
        try {
            route("cloud-q", quotaProvider, "real-model");
            route("cloud-bud", budgetProvider, "real-model");
            grant(alice, quotaProvider, false, 10L);
            grant(alice, budgetProvider, false, null);
            seedUpstreamUsage(alice, quotaProvider, 10, "0");
            seedUpstreamUsage(bob, budgetProvider, 5, "1.50");

            HttpResponse<String> quota = send(post("/v1/chat/completions", aliceToken, "plain", "q1",
                    "{\"model\":\"cloud-q\"}").build());
            assertThat(quota.statusCode()).isEqualTo(429);
            assertThat(quota.body()).contains("\"code\":\"insufficient_quota\"").contains("ext-q");

            HttpResponse<String> budget = send(post("/v1/chat/completions", aliceToken, "plain", "b1",
                    "{\"model\":\"cloud-bud\"}").build());
            assertThat(budget.statusCode()).isEqualTo(429);
            assertThat(budget.body()).contains("\"code\":\"budget_exceeded\"");
            assertThat(CALLS).doesNotContainKeys("q1", "b1");
            assertThat(meterRegistry.find("aibilly.quota.rejections").tag("kind", "budget").counter())
                    .isNotNull();
        } finally {
            removeGateway(quotaProvider);
            removeGateway(budgetProvider);
        }
    }

    @Test
    void contentFilterBlocksSecretsWithoutLeakingThem(org.springframework.boot.test.system.CapturedOutput output)
            throws Exception {
        var ext = externalProvider("ext-dlp", false, null);
        try {
            route("cloud-dlp", ext, "real-model");
            grant(alice, ext, false, null);
            String secret = "MIIEowIBAAKCAQEAsecretkeymaterial";
            String body = "{\"model\":\"cloud-dlp\",\"messages\":[{\"role\":\"user\",\"content\":"
                    + "\"key: -----BEGIN RSA PRIVATE KEY-----\\n" + secret + "\\n-----END RSA PRIVATE KEY-----\"}]}";

            HttpResponse<String> response = send(post("/v1/chat/completions", aliceToken, "plain", "f1", body).build());

            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(response.body()).contains("\"code\":\"content_filter_blocked\"")
                    .contains("secret.private-key").doesNotContain(secret);
            assertThat(CALLS).doesNotContainKey("f1");
            ApiUsageRecord row = awaitUsage(alice, 1).getFirst();
            assertThat(row.getStatusCode()).isEqualTo(400);
            assertThat(output.getAll()).contains("secret.private-key").doesNotContain(secret);
            assertThat(meterRegistry.find("aibilly.content.filter.hits")
                    .tags("rule", "secret.private-key", "action", "block").counter().count()).isGreaterThanOrEqualTo(1);
        } finally {
            removeGateway(ext);
        }
    }

    @Test
    void contentFilterRedactsPersonalDataInRequestsAndResponses(org.springframework.boot.test.system.CapturedOutput output)
            throws Exception {
        var ext = externalProvider("ext-red", true, null);
        systemAuthenticator.runWithSystem(() -> {
            BillingSettings settings = appSettings.load(BillingSettings.class);
            settings.setInternalHostPatterns("*.internal.example,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16");
            appSettings.save(settings);
        });
        try {
            route("cloud-red", ext, "real-model");
            grant(alice, ext, false, null);
            String body = "{\"model\":\"cloud-red\",\"system\":\"Call +7 (912) 345-67-89\",\"messages\":["
                    + "{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"mail ivan.petrov@corp.example, host db1.internal.example\"}]},"
                    + "{\"role\":\"tool\",\"tool_call_id\":\"t1\",\"content\":\"card 4111 1111 1111 1111 at 10.12.0.5\"}]}";

            HttpResponse<String> response = send(post("/v1/chat/completions", aliceToken, "plain-pii", "r1", body).build());

            assertThat(response.statusCode()).isEqualTo(200);
            String forwarded = CALLS.get("r1").body();
            assertThat(forwarded).contains("[REDACTED:pii.email]", "[REDACTED:pii.ru-phone]",
                            "[REDACTED:pii.card-number]", "[REDACTED:net.internal-host]", "[REDACTED:net.internal-ip]")
                    .doesNotContain("ivan.petrov", "345-67-89", "4111 1111", "db1.internal.example", "10.12.0.5")
                    .contains("\"tool_call_id\":\"t1\"");
            // response-side redaction of the external provider's answer
            assertThat(response.body()).contains("[REDACTED:pii.email]").doesNotContain("john.doe@example.com");
            ApiUsageRecord row = awaitUsage(alice, 1).getFirst();
            assertThat(row.getContentFilterHits()).isGreaterThanOrEqualTo(5);
            assertThat(output.getAll()).doesNotContain("ivan.petrov").doesNotContain("4111 1111");
        } finally {
            removeGateway(ext);
        }
    }

    @Test
    void metricsAreRecordedWithoutUsernames() throws Exception {
        double before = meterRegistry.find("aibilly.requests").tag("upstream", "local").counters().stream()
                .mapToDouble(c -> c.count()).sum();
        send(post("/v1/chat/completions", aliceToken, "plain", "m1", "{\"model\":\"m\"}").build());
        await(() -> meterRegistry.find("aibilly.requests").tag("upstream", "local").counters().stream()
                .mapToDouble(c -> c.count()).sum() > before, 5000);
        assertThat(meterRegistry.find("aibilly.tokens").tags("upstream", "local", "kind", "prompt").counter())
                .isNotNull();
        assertThat(meterRegistry.find("aibilly.request.duration").tag("upstream", "local").timer()).isNotNull();
        assertThat(meterRegistry.find("aibilly.inflight").tag("upstream", "local").gauge()).isNotNull();

        // No username ever becomes a tag value.
        assertThat(meterRegistry.getMeters()).allSatisfy(meter -> assertThat(meter.getId().getTags())
                .noneMatch(tag -> tag.getValue().contains(alice)));
    }
}
