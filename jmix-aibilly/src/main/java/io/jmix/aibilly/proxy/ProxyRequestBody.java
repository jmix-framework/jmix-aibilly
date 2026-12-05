package io.jmix.aibilly.proxy;

import org.jspecify.annotations.Nullable;
import io.jmix.aibilly.service.gateway.ContentFilter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Map;

/**
 * Reads what the proxy needs from a client request body — the {@code stream} flag and the
 * {@code model} — and applies the only two rewrites it ever makes:
 * <ul>
 *   <li>a streamed OpenAI-style request without {@code stream_options.include_usage} gets
 *       {@code include_usage: true}, so the final stream chunk carries the token counts the
 *       proxy meters;</li>
 *   <li>the output token cap: {@code max_tokens} (and, on chat completions,
 *       {@code max_completion_tokens}) is set to the cap when the client asks for more or sends
 *       none — a looping local model then stops at the cap at the latest.</li>
 * </ul>
 * <p>
 * Everything else is forwarded byte-for-byte: a body that needs no rewrite is passed through as
 * the original bytes, and an unparseable one too (the upstream then answers it). A rewritten
 * body is re-serialized with exact decimals, so numbers like {@code 0.10} survive unchanged. An
 * explicit {@code include_usage: false} is respected — the request is then metered from an
 * estimate (see {@link UsageExtractor}).
 */
public final class ProxyRequestBody {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    private ProxyRequestBody() {
    }

    /**
     * The body to send upstream and what was learned from it.
     *
     * @param body      the bytes to forward
     * @param streamed  whether the client asked for a stream
     * @param model     the requested model, if named
     * @param rewritten whether the body differs from what the client sent
     * @param clamped   whether the output token limit was lowered or set to the cap
     * @param blockedBy the content-filter rule that blocks the request, or {@code null}
     * @param filterHits redactions per content-filter rule code (never the matched text)
     */
    public record Prepared(byte[] body, boolean streamed, @Nullable String model, boolean rewritten,
                           boolean clamped, @Nullable String blockedBy, Map<String, Integer> filterHits) {

        Prepared(byte[] body, boolean streamed, @Nullable String model, boolean rewritten, boolean clamped) {
            this(body, streamed, model, rewritten, clamped, null, Map.of());
        }

        /**
         * @return total redactions
         */
        public int filterHitCount() {
            return filterHits.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    /**
     * The requested model, without preparing anything.
     *
     * @param body the raw body
     * @return the {@code model} string, or {@code null}
     */
    public static @Nullable String requestedModel(byte[] body) {
        if (body.length == 0) {
            return null;
        }
        try {
            JsonNode model = MAPPER.readTree(body).path("model");
            return model.isString() ? model.stringValue() : null;
        } catch (JacksonException e) {
            return null;
        }
    }

    /**
     * The end user a client named in the body: OpenAI's top-level {@code user}, else Anthropic's
     * {@code metadata.user_id}. Not trimmed or capped here.
     *
     * @param body the client's raw body
     * @return the value, or {@code null} if absent, not a string or not JSON
     */
    public static @Nullable String endUser(byte[] body) {
        if (body.length == 0) {
            return null;
        }
        try {
            JsonNode root = MAPPER.readTree(body);
            JsonNode user = root.path("user");
            if (user.isString()) {
                return user.stringValue();
            }
            JsonNode userId = root.path("metadata").path("user_id");
            return userId.isString() ? userId.stringValue() : null;
        } catch (JacksonException e) {
            return null;
        }
    }

    /**
     * {@link #prepare(ProxyEndpoint, byte[], long)} without an output cap.
     *
     * @param endpoint the target endpoint
     * @param body     the client's raw body
     * @return the body to forward
     */
    public static Prepared prepare(ProxyEndpoint endpoint, byte[] body) {
        return prepare(endpoint, body, 0L);
    }

    /**
     * @param endpoint        the target endpoint
     * @param body            the client's raw body (may be empty, e.g. for {@code GET /v1/models})
     * @param maxOutputTokens the output token cap; {@code 0} = none
     * @return the body to forward, with the stream flag and model
     */
    public static Prepared prepare(ProxyEndpoint endpoint, byte[] body, long maxOutputTokens) {
        return prepare(endpoint, body, maxOutputTokens, null, null);
    }

    /**
     * The full preparation for a routed request: content filter first (a BLOCK match stops
     * everything and leaves the body untouched), then the upstream model name, the output cap and
     * {@code include_usage}.
     *
     * @param endpoint        the target endpoint
     * @param body            the client's raw body
     * @param maxOutputTokens the output token cap; {@code 0} = none
     * @param upstreamModel   the model name to send upstream, or {@code null} to keep the requested one
     * @param filter          the content filter of the target provider, or {@code null} for none
     * @return the body to forward and what was done
     */
    public static Prepared prepare(ProxyEndpoint endpoint, byte[] body, long maxOutputTokens,
                                   @Nullable String upstreamModel, @Nullable ContentFilter filter) {
        if (body.length == 0) {
            return new Prepared(body, false, null, false, false);
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(body);
        } catch (JacksonException e) {
            return new Prepared(body, false, null, false, false);
        }
        if (!(root instanceof ObjectNode object)) {
            return new Prepared(body, false, null, false, false);
        }
        boolean streamed = object.path("stream").isBoolean() && object.path("stream").booleanValue();
        JsonNode modelNode = object.path("model");
        String model = modelNode.isString() ? modelNode.stringValue() : null;

        Map<String, Integer> hits = Map.of();
        boolean filtered = false;
        if (filter != null && !filter.isEmpty()) {
            ContentFilter.Outcome outcome = filter.filterRequest(object);
            if (outcome.blockedBy() != null) {
                return new Prepared(body, streamed, model, false, false, outcome.blockedBy(), outcome.hits());
            }
            hits = outcome.hits();
            filtered = outcome.changed();
        }
        boolean renamed = upstreamModel != null && !upstreamModel.equals(model);
        if (renamed) {
            object.put("model", upstreamModel);
        }
        boolean clamped = endpoint.metered() && maxOutputTokens > 0 && clamp(endpoint, object, maxOutputTokens);
        boolean usageInjected = streamed && endpoint.style() == ProxyEndpoint.ApiStyle.OPENAI
                && injectIncludeUsage(object);
        if (!clamped && !usageInjected && !renamed && !filtered) {
            return new Prepared(body, streamed, model, false, false, null, hits);
        }
        return new Prepared(MAPPER.writeValueAsBytes(object), streamed, model, true, clamped, null, hits);
    }

    /**
     * Applies the output cap: every limit field the client sent that is missing a sane value
     * (absent, non-numeric, &lt;= 0 — llama.cpp reads -1 as "no limit") or exceeds the cap is set
     * to the cap; if the client sent none, {@code max_tokens} is added.
     */
    private static boolean clamp(ProxyEndpoint endpoint, ObjectNode object, long cap) {
        String[] fields = endpoint == ProxyEndpoint.CHAT_COMPLETIONS
                ? new String[]{"max_tokens", "max_completion_tokens"}
                : new String[]{"max_tokens"};
        boolean present = false;
        boolean changed = false;
        for (String field : fields) {
            JsonNode value = object.get(field);
            if (value == null || value.isNull()) {
                continue;
            }
            present = true;
            boolean sane = value.isIntegralNumber() && value.canConvertToLong()
                    && value.longValue() > 0 && value.longValue() <= cap;
            if (!sane) {
                object.put(field, cap);
                changed = true;
            }
        }
        if (!present) {
            object.put("max_tokens", cap);
            changed = true;
        }
        return changed;
    }

    private static boolean injectIncludeUsage(ObjectNode object) {
        JsonNode options = object.path("stream_options");
        if (options.isObject() && options.has("include_usage")) {
            return false;
        }
        ObjectNode streamOptions = options.isObject() ? (ObjectNode) options : object.putObject("stream_options");
        streamOptions.put("include_usage", true);
        return true;
    }
}
