package io.jmix.aibilly.billing;

import io.jmix.aibilly.proxy.ProxyEndpoint;
import io.jmix.aibilly.proxy.ProxyRequestBody;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The proxy's only body rewrite — {@code stream_options.include_usage=true} on a streamed
 * OpenAI-style request that lacks it — and the byte-for-byte pass-through everywhere else.
 */
class ProxyRequestBodyTest {

    private static byte[] json(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String text(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    @Test
    void injectsIncludeUsageIntoStreamedChatCompletion() {
        byte[] body = json("{\"model\":\"m1\",\"stream\":true,\"temperature\":0.10,\"messages\":[]}");

        ProxyRequestBody.Prepared prepared = ProxyRequestBody.prepare(ProxyEndpoint.CHAT_COMPLETIONS, body);

        assertThat(prepared.streamed()).isTrue();
        assertThat(prepared.rewritten()).isTrue();
        assertThat(prepared.model()).isEqualTo("m1");
        assertThat(text(prepared.body()))
                .contains("\"stream_options\":{\"include_usage\":true}")
                .contains("\"temperature\":0.10")   // exact decimals survive the rewrite
                .startsWith("{\"model\":\"m1\",\"stream\":true"); // key order kept
    }

    @Test
    void keepsOtherStreamOptionsWhenInjecting() {
        byte[] body = json("{\"stream\":true,\"stream_options\":{\"foo\":1},\"prompt\":\"x\"}");

        ProxyRequestBody.Prepared prepared = ProxyRequestBody.prepare(ProxyEndpoint.COMPLETIONS, body);

        assertThat(text(prepared.body())).contains("\"stream_options\":{\"foo\":1,\"include_usage\":true}");
    }

    @Test
    void leavesAnExplicitIncludeUsageAlone() {
        byte[] body = json("{\"stream\":true,\"stream_options\":{\"include_usage\":false}}");

        ProxyRequestBody.Prepared prepared = ProxyRequestBody.prepare(ProxyEndpoint.CHAT_COMPLETIONS, body);

        assertThat(prepared.rewritten()).isFalse();
        assertThat(prepared.body()).isSameAs(body);
    }

    @Test
    void passesNonStreamedRequestsThroughUnchanged() {
        byte[] body = json("{ \"model\" : \"m2\", \"messages\": [] }");

        ProxyRequestBody.Prepared prepared = ProxyRequestBody.prepare(ProxyEndpoint.CHAT_COMPLETIONS, body);

        assertThat(prepared.streamed()).isFalse();
        assertThat(prepared.rewritten()).isFalse();
        assertThat(prepared.body()).isSameAs(body);
        assertThat(prepared.model()).isEqualTo("m2");
    }

    @Test
    void neverRewritesAnthropicMessages() {
        byte[] body = json("{\"model\":\"claude\",\"stream\":true,\"max_tokens\":10,\"messages\":[]}");

        ProxyRequestBody.Prepared prepared = ProxyRequestBody.prepare(ProxyEndpoint.MESSAGES, body);

        assertThat(prepared.streamed()).isTrue();
        assertThat(prepared.rewritten()).isFalse();
        assertThat(prepared.body()).isSameAs(body);
    }

    @Test
    void forwardsUnparseableAndEmptyBodiesAsIs() {
        byte[] broken = json("{\"stream\":true,");
        assertThat(ProxyRequestBody.prepare(ProxyEndpoint.CHAT_COMPLETIONS, broken).body()).isSameAs(broken);
        assertThat(ProxyRequestBody.prepare(ProxyEndpoint.CHAT_COMPLETIONS, broken).streamed()).isFalse();

        byte[] empty = new byte[0];
        assertThat(ProxyRequestBody.prepare(ProxyEndpoint.MODELS, empty).body()).isSameAs(empty);

        byte[] array = json("[1,2]");
        assertThat(ProxyRequestBody.prepare(ProxyEndpoint.CHAT_COMPLETIONS, array).body()).isSameAs(array);
    }

    @Test
    void endpointLookupIsExact() {
        assertThat(ProxyEndpoint.fromPath("/v1/chat/completions")).isEqualTo(ProxyEndpoint.CHAT_COMPLETIONS);
        assertThat(ProxyEndpoint.fromPath("/v1/models/")).isEqualTo(ProxyEndpoint.MODELS);
        assertThat(ProxyEndpoint.fromPath("/v1/embeddings")).isNull();
        assertThat(ProxyEndpoint.fromPath("/v1")).isNull();
    }

    @Test
    void clampAddsMaxTokensWhenTheClientSentNone() {
        ProxyRequestBody.Prepared prepared = ProxyRequestBody.prepare(ProxyEndpoint.CHAT_COMPLETIONS,
                json("{\"model\":\"m\",\"messages\":[]}"), 16384L);

        assertThat(prepared.clamped()).isTrue();
        assertThat(text(prepared.body())).isEqualTo("{\"model\":\"m\",\"messages\":[],\"max_tokens\":16384}");
    }

    @Test
    void clampLowersTooLargeOrUnboundedLimits() {
        ProxyRequestBody.Prepared openAi = ProxyRequestBody.prepare(ProxyEndpoint.CHAT_COMPLETIONS,
                json("{\"max_completion_tokens\":100000,\"max_tokens\":-1}"), 4096L);
        assertThat(openAi.clamped()).isTrue();
        assertThat(text(openAi.body())).isEqualTo("{\"max_completion_tokens\":4096,\"max_tokens\":4096}");

        ProxyRequestBody.Prepared anthropic = ProxyRequestBody.prepare(ProxyEndpoint.MESSAGES,
                json("{\"model\":\"c\",\"max_tokens\":64000,\"stream\":true}"), 4096L);
        assertThat(anthropic.clamped()).isTrue();
        assertThat(text(anthropic.body())).contains("\"max_tokens\":4096").doesNotContain("stream_options");

        ProxyRequestBody.Prepared legacy = ProxyRequestBody.prepare(ProxyEndpoint.COMPLETIONS,
                json("{\"prompt\":\"x\",\"max_tokens\":\"lots\"}"), 4096L);
        assertThat(text(legacy.body())).contains("\"max_tokens\":4096");
    }

    @Test
    void clampLeavesALimitWithinTheCapUntouched() {
        byte[] body = json("{\"model\":\"m\",\"max_tokens\":512}");

        ProxyRequestBody.Prepared prepared = ProxyRequestBody.prepare(ProxyEndpoint.CHAT_COMPLETIONS, body, 4096L);

        assertThat(prepared.clamped()).isFalse();
        assertThat(prepared.rewritten()).isFalse();
        assertThat(prepared.body()).isSameAs(body);
    }

    @Test
    void zeroCapDisablesClampingAndModelsAreNeverClamped() {
        byte[] body = json("{\"model\":\"m\"}");
        assertThat(ProxyRequestBody.prepare(ProxyEndpoint.CHAT_COMPLETIONS, body, 0L).clamped()).isFalse();
        assertThat(ProxyRequestBody.prepare(ProxyEndpoint.MODELS, body, 4096L).clamped()).isFalse();
    }
}
