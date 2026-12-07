package io.jmix.aibilly.proxy;

import io.jmix.aibilly.service.BillingPricing;
import io.jmix.aibilly.service.MeteredRequest;
import io.jmix.aibilly.service.ProxyLimits;
import io.netty.handler.timeout.ReadTimeoutException;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Subscription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Scheduler;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One in-flight proxied request after the servlet thread has been released: relays the upstream
 * {@link ProxySignal}s to the async servlet response, feeds the bytes to a
 * {@link UsageExtractor} on the way (and through the response redactor of an external provider),
 * and records exactly one usage row when the exchange ends — however it ends (completed,
 * upstream failure, client gone, container error, loop cut-off) — releasing its concurrency
 * slots, updating the provider's budget and the metrics at the same point.
 * <p>
 * A client that goes away is noticed on the next write (a broken pipe); the exchange then
 * cancels its upstream subscription, which closes the upstream connection so the model server
 * stops generating. A streamed answer the {@link LoopGuard} flags as looping is cut the same
 * way, after the client has been sent a proper length-limited finish.
 * <p>
 * Threading: the upstream is read on reactor-netty's event loop and handed over
 * ({@code publishOn}) to the proxy I/O scheduler, whose threads do the blocking servlet writes,
 * so a slow client never stalls an event loop and no servlet thread waits on the model. Each
 * chunk is written and flushed as it arrives — an SSE stream reaches the client unbuffered.
 */
final class ProxyExchange extends BaseSubscriber<ProxySignal> {

    private static final Logger log = LoggerFactory.getLogger(ProxyExchange.class);

    private static final Set<String> SKIPPED_RESPONSE_HEADERS = Set.of(
            "connection", "keep-alive", "transfer-encoding", "te", "trailer", "upgrade", "content-length",
            "set-cookie", "proxy-authenticate", "proxy-connection");

    private static final int PREFETCH = 32;

    /**
     * Recorded (never sent) when the client left before the upstream answered — nginx's 499.
     */
    static final int CLIENT_CLOSED_REQUEST = 499;

    private final AsyncContext asyncContext;
    private final HttpServletResponse response;
    private final ExchangeContext ctx;

    private final AtomicBoolean finished = new AtomicBoolean();
    private volatile boolean clientCancelled;
    private volatile int status = HttpServletResponse.SC_BAD_GATEWAY;
    private volatile boolean headWritten;
    private volatile boolean loopAborted;
    private volatile boolean firstByteSeen;
    private @Nullable UsageExtractor extractor;
    private @Nullable ResponseRedactor redactor;

    ProxyExchange(AsyncContext asyncContext, HttpServletResponse response, ExchangeContext ctx) {
        this.asyncContext = asyncContext;
        this.response = response;
        this.ctx = ctx;
    }

    /**
     * Subscribes to the upstream and returns at once.
     *
     * @param upstream  the exchange, head first
     * @param scheduler where the blocking servlet writes run
     */
    void start(Flux<ProxySignal> upstream, Scheduler scheduler) {
        ctx.metrics().inFlight(ctx.upstream().code()).incrementAndGet();
        asyncContext.addListener(new AsyncListener() {
            @Override
            public void onComplete(AsyncEvent event) {
                // finish() completed the context itself
            }

            @Override
            public void onTimeout(AsyncEvent event) {
                abort(false);
            }

            @Override
            public void onError(AsyncEvent event) {
                abort(true);
            }

            @Override
            public void onStartAsync(AsyncEvent event) {
                // not re-dispatched
            }
        });
        upstream.publishOn(scheduler, PREFETCH)
                .doOnDiscard(ProxySignal.Chunk.class, ProxySignal.Chunk::release)
                .subscribe(this);
    }

    @Override
    protected void hookOnSubscribe(Subscription subscription) {
        subscription.request(Long.MAX_VALUE);
    }

    @Override
    protected void hookOnNext(ProxySignal signal) {
        if (finished.get()) {
            if (signal instanceof ProxySignal.Chunk chunk) {
                chunk.release();
            }
            return;
        }
        try {
            switch (signal) {
                case ProxySignal.Head head -> writeHead(head);
                case ProxySignal.Chunk chunk -> writeChunk(chunk);
            }
        } catch (IOException | IllegalStateException e) {
            // The client went away (broken pipe / reset) or the container closed the response.
            log.debug("Client of {} {} went away: {}", ctx.endpoint().path(), ctx.identity().tokenPrefix(), e.toString());
            abort(true);
        }
    }

    @Override
    protected void hookOnError(Throwable throwable) {
        boolean timeout = isTimeout(throwable);
        ctx.metrics().upstreamError(ctx.upstream().code(), timeout ? "timeout" : "error");
        if (!response.isCommitted() && !finished.get()) {
            ProxyErrors.Kind kind = timeout ? ProxyErrors.Kind.GATEWAY_TIMEOUT : ProxyErrors.Kind.BAD_GATEWAY;
            status = kind.status();
            log.warn("Upstream {} ({}) failed before responding: {}", ctx.upstream().code(), ctx.endpoint().path(),
                    throwable.toString());
            try {
                ProxyErrors.write(response, kind, ctx.endpoint().style(), timeout
                        ? "The model server did not respond in time"
                        : "The model server is unavailable");
            } catch (IOException | IllegalStateException e) {
                clientCancelled = true;
            }
        } else {
            log.warn("Upstream {} stream broke off: {}", ctx.upstream().code(), throwable.toString());
        }
        finish();
    }

    @Override
    protected void hookOnComplete() {
        ResponseRedactor r = redactor;
        if (r != null && !finished.get()) {
            try {
                byte[] rest = r.flush();
                if (rest.length > 0) {
                    ServletOutputStream out = response.getOutputStream();
                    out.write(rest);
                    out.flush();
                }
            } catch (IOException | IllegalStateException e) {
                clientCancelled = true;
            }
        }
        finish();
    }

    private void writeHead(ProxySignal.Head head) throws IOException {
        status = head.status();
        headWritten = true;
        if (head.status() >= 500) {
            ctx.metrics().upstreamError(ctx.upstream().code(), "status_5xx");
        }
        response.setStatus(head.status());
        HttpHeaders headers = head.headers();
        headers.forEach((name, values) -> {
            if (!SKIPPED_RESPONSE_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                for (String value : values) {
                    response.addHeader(name, value);
                }
            }
        });
        MediaType contentType = headers.getContentType();
        boolean eventStream = contentType != null && MediaType.TEXT_EVENT_STREAM.isCompatibleWith(contentType);
        if (eventStream) {
            // Tell a buffering reverse proxy (nginx) to pass the stream through as it comes.
            response.setHeader("X-Accel-Buffering", "no");
        }
        ProxyLimits limits = ctx.limits();
        LoopGuard loopGuard = eventStream && limits.loopGuardEnabled() && ctx.endpoint().metered()
                ? new LoopGuard(limits.loopGuardTailChars(), limits.loopGuardMinRepeats())
                : null;
        extractor = new UsageExtractor(ctx.endpoint().style(), eventStream, ctx.endpoint() == ProxyEndpoint.COMPLETIONS,
                loopGuard);
        boolean json = contentType != null && (eventStream || MediaType.APPLICATION_JSON.isCompatibleWith(contentType));
        if (!ctx.responseFilter().isEmpty() && json && head.status() < 400) {
            redactor = new ResponseRedactor(ctx.responseFilter(), eventStream);
        }
        response.flushBuffer();
    }

    private void writeChunk(ProxySignal.Chunk chunk) throws IOException {
        byte[] bytes = chunk.drain();
        if (bytes.length == 0) {
            return;
        }
        if (!firstByteSeen) {
            firstByteSeen = true;
            ctx.metrics().timeToFirstToken(ctx.upstream().code(), ctx.labels().route(), elapsed());
        }
        UsageExtractor usage = extractor;
        int cut = -1;
        byte[] finishEvents = null;
        if (usage != null) {
            synchronized (usage) {
                cut = usage.acceptUntilLoop(bytes, 0, bytes.length);
                if (cut >= 0) {
                    finishEvents = usage.loopFinishEvents();
                }
            }
        }
        int length = cut < 0 ? bytes.length : cut;
        ServletOutputStream out = response.getOutputStream();
        ResponseRedactor r = redactor;
        if (r != null) {
            out.write(r.process(bytes, 0, length));
        } else {
            out.write(bytes, 0, length);
        }
        if (cut < 0) {
            out.flush();
            return;
        }
        // The answer is looping: forward up to the event that tripped the guard, close the stream
        // as a length-limited finish, and cancel the upstream so the model server frees the GPU.
        loopAborted = true;
        ctx.metrics().loopAborted(ctx.upstream().code(), ctx.labels().route());
        log.warn("Cut off a looping answer on {} via {} for API token {} after {} ms (tail of {} chars repeated {}+ times)",
                ctx.endpoint().path(), ctx.upstream().code(), ctx.identity().tokenPrefix(), elapsed().toMillis(),
                ctx.limits().loopGuardTailChars(), ctx.limits().loopGuardMinRepeats());
        if (r != null) {
            out.write(r.flush());
        }
        out.write(finishEvents);
        out.flush();
        dispose();
        finish();
    }

    /**
     * Ends the exchange early: cancels the upstream (which stops generation on the model server)
     * and completes the response.
     *
     * @param byClient whether the client caused it
     */
    private void abort(boolean byClient) {
        if (byClient) {
            clientCancelled = true;
        }
        dispose();
        finish();
    }

    private void finish() {
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        try {
            asyncContext.complete();
        } catch (RuntimeException e) {
            log.debug("Completing the async context of {} failed: {}", ctx.endpoint().path(), e.toString());
        }
        try {
            account();
        } finally {
            releaseSlot();
        }
    }

    /**
     * Metrics and the usage row of the finished request.
     */
    private void account() {
        UsageExtractor usage = extractor;
        UsageExtractor.Usage found;
        if (usage != null) {
            synchronized (usage) {
                found = usage.finish();
            }
        } else {
            found = new UsageExtractor.Usage(null, 0, 0, false);
        }
        if (clientCancelled && !headWritten) {
            status = CLIENT_CLOSED_REQUEST;
        }
        ProxyRequestBody.Prepared request = ctx.request();
        // keyed by the requested model (per-model prices); the served one only as a fallback
        String model = request.model() != null ? request.model() : found.model();
        BigDecimal cost = BillingPricing.round(ctx.pricing().rawCost(model, ctx.upstream().id(),
                found.promptTokens(), found.completionTokens()));
        Duration duration = elapsed();
        ResponseRedactor r = redactor;
        if (r != null) {
            r.hits().forEach((rule, n) -> {
                ctx.metrics().contentFilterHit(ctx.upstream().code(), rule, "redact", "response", n);
                log.warn("Content filter rule {} redacted {} match(es) in a response of upstream {} for {}",
                        rule, n, ctx.upstream().code(), ctx.identity().subjectLabel());
            });
        }
        ctx.metrics().requestFinished(ctx.labels(), status, request.streamed(), found.promptTokens(),
                found.completionTokens(), cost.doubleValue(), duration);
        if (ctx.endpoint().metered()) {
            ctx.recorder().record(new MeteredRequest(ctx.identity().tokenId(), ctx.identity().username(),
                    ctx.identity().applicationId(), ctx.requestedAt(), ctx.endpoint().path(), model,
                    found.promptTokens(), found.completionTokens(), found.reported(), status, duration.toMillis(),
                    request.streamed(), clientCancelled, request.clamped(), loopAborted,
                    ctx.upstream().id(), cost, request.filterHitCount(), ctx.identity().endUser()));
            try {
                ctx.budgetTracker().recorded(ctx.upstream(), cost);
            } catch (RuntimeException e) {
                log.warn("Budget tracking failed for upstream {}: {}", ctx.upstream().code(), e.toString());
            }
        }
    }

    /**
     * Frees the concurrency slot only once the request's usage row is written (the client already
     * has its response): a request counts as in flight until it is fully accounted, so whoever
     * waits for "nothing in flight" — a shutdown, a test — sees every usage row.
     */
    private void releaseSlot() {
        ctx.metrics().inFlight(ctx.upstream().code()).decrementAndGet();
        ProxyConcurrencyLimiter.Permit permit = ctx.permit();
        if (permit != null) {
            permit.release();
        }
    }

    private Duration elapsed() {
        return Duration.ofNanos(System.nanoTime() - ctx.startNanos());
    }

    private static boolean isTimeout(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = t.getCause()) {
            if (t instanceof ReadTimeoutException || t instanceof TimeoutException
                    || t.getClass().getSimpleName().contains("Timeout")) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return the hits recorded so far (tests)
     */
    Map<String, Integer> responseHits() {
        ResponseRedactor r = redactor;
        return r == null ? Map.of() : r.hits();
    }
}
