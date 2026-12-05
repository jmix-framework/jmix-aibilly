package io.jmix.aibilly.proxy;

import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Reads token usage out of an upstream response as it passes through, without holding the
 * response back: bytes are fed in chunk by chunk ({@link #accept(byte[], int, int)}) in the
 * order they are forwarded to the client, and {@link #finish()} yields what was found.
 * <p>
 * <b>Streams</b> (SSE) are parsed line by line; a line may be split across chunks at any byte.
 * <ul>
 *   <li><i>OpenAI</i> ({@code /v1/chat/completions}, {@code /v1/completions}): the chunk with a
 *       non-null {@code usage} object — sent last when {@code stream_options.include_usage} is
 *       on — gives {@code prompt_tokens}/{@code completion_tokens}.</li>
 *   <li><i>Anthropic</i> ({@code /v1/messages}): {@code message_start} gives
 *       {@code message.usage.input_tokens} (plus cache input tokens, if any); each
 *       {@code message_delta} gives the cumulative {@code usage.output_tokens}.</li>
 * </ul>
 * <b>Non-streamed</b> responses are buffered (up to {@value #MAX_BODY_BYTES} bytes — a side
 * copy; the client is not kept waiting) and parsed once at the end, reading the same
 * {@code usage} fields.
 * <p>
 * <b>A stream cut off mid-way</b> (client cancel, upstream failure) usually lacks the final
 * usage. Then the completion count is <em>estimated</em> as the number of content-bearing deltas
 * seen (llama.cpp-style servers stream one token per delta) and {@link Usage#reported()} is
 * {@code false}; whatever the stream did report (Anthropic's input tokens arrive first) is kept.
 */
public final class UsageExtractor {

    static final int MAX_BODY_BYTES = 8 * 1024 * 1024;
    static final int MAX_LINE_BYTES = 4 * 1024 * 1024;

    private static final JsonMapper MAPPER = JsonMapper.shared();

    /**
     * What a response said about its token usage.
     *
     * @param model            the model the response named, if any
     * @param promptTokens     prompt / input tokens
     * @param completionTokens completion / output tokens
     * @param reported         {@code true} when the upstream reported the completion count itself
     */
    public record Usage(@Nullable String model, long promptTokens, long completionTokens, boolean reported) {
    }

    private final ProxyEndpoint.ApiStyle style;
    private final boolean streamed;
    private final boolean textCompletion;
    private final @Nullable LoopGuard loopGuard;
    private boolean loopDetected;

    private @Nullable String lastId;
    private long lastCreated;
    private int openContentBlock = -1;

    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    private boolean overflow;

    private @Nullable String model;
    private long promptTokens;
    private long completionTokens;
    private boolean completionReported;
    private long contentDeltas;

    /**
     * @param style    the endpoint's dialect
     * @param streamed whether the response is an SSE stream
     */
    public UsageExtractor(ProxyEndpoint.ApiStyle style, boolean streamed) {
        this(style, streamed, false, null);
    }

    /**
     * @param style          the endpoint's dialect
     * @param streamed       whether the response is an SSE stream
     * @param textCompletion whether the endpoint is the legacy {@code /v1/completions}
     * @param loopGuard      watches the streamed answer text for a loop; {@code null} = no guard
     */
    public UsageExtractor(ProxyEndpoint.ApiStyle style, boolean streamed, boolean textCompletion,
                          @Nullable LoopGuard loopGuard) {
        this.style = style;
        this.streamed = streamed;
        this.textCompletion = textCompletion;
        this.loopGuard = streamed ? loopGuard : null;
    }

    /**
     * Feeds the next slice and reports where a detected loop cuts it.
     *
     * @param bytes  the source array
     * @param offset where the slice starts
     * @param length how many bytes
     * @return {@code -1} normally; when the loop guard fired inside this slice, the array index
     * just past the SSE line that triggered it — the relay forwards the slice only up to there
     */
    public int acceptUntilLoop(byte[] bytes, int offset, int length) {
        if (loopDetected) {
            return offset;
        }
        if (!streamed) {
            if (!overflow && buffer.size() + length <= MAX_BODY_BYTES) {
                buffer.write(bytes, offset, length);
            } else {
                overflow = true;
            }
            return -1;
        }
        int lineStart = offset;
        int end = offset + length;
        for (int i = offset; i < end; i++) {
            if (bytes[i] == '\n') {
                appendToLine(bytes, lineStart, i - lineStart);
                completeLine();
                lineStart = i + 1;
                if (loopDetected) {
                    return i + 1;
                }
            }
        }
        appendToLine(bytes, lineStart, end - lineStart);
        return -1;
    }

    /**
     * @return whether the loop guard fired
     */
    public boolean loopDetected() {
        return loopDetected;
    }

    /**
     * The SSE bytes that end a stream cut off by the loop guard as a proper, length-limited
     * finish, to be written right after the slice up to {@link #acceptUntilLoop}'s cut index:
     * a blank line closing the event in progress, then
     * <ul>
     *   <li>OpenAI — a last chunk with {@code finish_reason: "length"} and {@code data: [DONE]};</li>
     *   <li>Anthropic — {@code content_block_stop} for the open block, {@code message_delta}
     *       with {@code stop_reason: "max_tokens"}, and {@code message_stop}.</li>
     * </ul>
     *
     * @return the closing events
     */
    public byte[] loopFinishEvents() {
        StringBuilder out = new StringBuilder("\n");
        if (style == ProxyEndpoint.ApiStyle.ANTHROPIC) {
            if (openContentBlock >= 0) {
                out.append("event: content_block_stop\ndata: {\"type\":\"content_block_stop\",\"index\":")
                        .append(openContentBlock).append("}\n\n");
            }
            ObjectNode delta = MAPPER.createObjectNode();
            delta.put("type", "message_delta");
            ObjectNode stop = delta.putObject("delta");
            stop.put("stop_reason", "max_tokens");
            stop.putNull("stop_sequence");
            delta.putObject("usage").put("output_tokens", Math.max(completionTokens, contentDeltas));
            out.append("event: message_delta\ndata: ").append(MAPPER.writeValueAsString(delta)).append("\n\n");
            out.append("event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n");
        } else {
            ObjectNode chunk = MAPPER.createObjectNode();
            chunk.put("id", lastId != null ? lastId : "chatcmpl-proxy");
            chunk.put("object", textCompletion ? "text_completion" : "chat.completion.chunk");
            chunk.put("created", lastCreated > 0 ? lastCreated : System.currentTimeMillis() / 1000L);
            if (model != null) {
                chunk.put("model", model);
            }
            ObjectNode choice = chunk.putArray("choices").addObject();
            choice.put("index", 0);
            if (textCompletion) {
                choice.put("text", "");
            } else {
                choice.putObject("delta");
            }
            choice.put("finish_reason", "length");
            out.append("data: ").append(MAPPER.writeValueAsString(chunk)).append("\n\n");
            out.append("data: [DONE]\n\n");
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Feeds the next slice of response bytes.
     *
     * @param bytes  the source array
     * @param offset where the slice starts
     * @param length how many bytes
     */
    public void accept(byte[] bytes, int offset, int length) {
        acceptUntilLoop(bytes, offset, length);
    }

    /**
     * @param bytes a whole slice of response bytes
     */
    public void accept(byte[] bytes) {
        accept(bytes, 0, bytes.length);
    }

    /**
     * Ends the response and reports what was found. A trailing line without a newline (a stream
     * cut mid-line) is still parsed if it is complete JSON.
     *
     * @return the usage
     */
    public Usage finish() {
        if (streamed) {
            completeLine();
        } else if (!overflow && buffer.size() > 0) {
            readBody(buffer.toByteArray());
        }
        if (completionReported) {
            return new Usage(model, promptTokens, completionTokens, true);
        }
        return new Usage(model, promptTokens, Math.max(completionTokens, contentDeltas), false);
    }

    private void appendToLine(byte[] bytes, int offset, int length) {
        if (length <= 0) {
            return;
        }
        if (buffer.size() + length > MAX_LINE_BYTES) {
            overflow = true;
            return;
        }
        buffer.write(bytes, offset, length);
    }

    private void completeLine() {
        if (overflow) {
            overflow = false;
            buffer.reset();
            return;
        }
        if (buffer.size() == 0) {
            return;
        }
        String line = buffer.toString(StandardCharsets.UTF_8).strip();
        buffer.reset();
        if (!line.startsWith("data:")) {
            return; // event:, id:, retry:, comments and blank separators carry no usage
        }
        String data = line.substring("data:".length()).strip();
        if (data.isEmpty() || "[DONE]".equals(data)) {
            return;
        }
        JsonNode event;
        try {
            event = MAPPER.readTree(data);
        } catch (JacksonException e) {
            return;
        }
        if (style == ProxyEndpoint.ApiStyle.ANTHROPIC) {
            readAnthropicEvent(event);
        } else {
            readOpenAiChunk(event);
        }
    }

    private void readOpenAiChunk(JsonNode chunk) {
        rememberModel(chunk.path("model"));
        if (chunk.path("id").isString()) {
            lastId = chunk.path("id").stringValue();
        }
        if (chunk.path("created").canConvertToLong()) {
            lastCreated = chunk.path("created").asLong(lastCreated);
        }
        JsonNode usage = chunk.path("usage");
        if (usage.isObject()) {
            promptTokens = usage.path("prompt_tokens").asLong(promptTokens);
            completionTokens = usage.path("completion_tokens").asLong(completionTokens);
            completionReported = completionReported || usage.has("completion_tokens");
        }
        for (JsonNode choice : chunk.path("choices")) {
            if (hasText(choice.path("delta").path("content"))
                    || hasText(choice.path("delta").path("reasoning_content"))
                    || !choice.path("delta").path("tool_calls").isMissingNode() && choice.path("delta").path("tool_calls").size() > 0
                    || hasText(choice.path("text"))) {
                contentDeltas++;
            }
            // Only the visible answer is loop-checked; reasoning_content is the server's business.
            guard(choice.path("delta").path("content"));
            guard(choice.path("text"));
        }
    }

    private void readAnthropicEvent(JsonNode event) {
        String type = event.path("type").asString("");
        switch (type) {
            case "message_start" -> {
                JsonNode message = event.path("message");
                rememberModel(message.path("model"));
                readAnthropicUsage(message.path("usage"), false);
            }
            case "message_delta" -> readAnthropicUsage(event.path("usage"), true);
            case "content_block_start" -> openContentBlock = event.path("index").asInt(0);
            case "content_block_stop" -> openContentBlock = -1;
            case "content_block_delta" -> {
                contentDeltas++;
                openContentBlock = event.path("index").asInt(Math.max(0, openContentBlock));
                JsonNode delta = event.path("delta");
                if ("text_delta".equals(delta.path("type").asString(""))) {
                    guard(delta.path("text"));
                }
            }
            default -> {
                // content_block_start/stop, message_stop, ping, error: nothing to meter
            }
        }
    }

    private void readAnthropicUsage(JsonNode usage, boolean finalCount) {
        if (!usage.isObject()) {
            return;
        }
        if (usage.has("input_tokens")) {
            promptTokens = usage.path("input_tokens").asLong(0L)
                    + usage.path("cache_creation_input_tokens").asLong(0L)
                    + usage.path("cache_read_input_tokens").asLong(0L);
        }
        if (usage.has("output_tokens")) {
            completionTokens = usage.path("output_tokens").asLong(completionTokens);
            completionReported = completionReported || finalCount;
        }
    }

    private void readBody(byte[] body) {
        JsonNode root;
        try {
            root = MAPPER.readTree(body);
        } catch (JacksonException e) {
            return;
        }
        rememberModel(root.path("model"));
        JsonNode usage = root.path("usage");
        if (!usage.isObject()) {
            return;
        }
        if (style == ProxyEndpoint.ApiStyle.ANTHROPIC) {
            readAnthropicUsage(usage, true);
        } else {
            promptTokens = usage.path("prompt_tokens").asLong(0L);
            completionTokens = usage.path("completion_tokens").asLong(0L);
            completionReported = usage.has("completion_tokens");
        }
    }

    private void rememberModel(JsonNode node) {
        if (node.isString() && !node.stringValue().isBlank()) {
            model = node.stringValue();
        }
    }

    private void guard(JsonNode text) {
        if (loopGuard != null && hasText(text) && loopGuard.append(text.stringValue())) {
            loopDetected = true;
        }
    }

    private static boolean hasText(JsonNode node) {
        return node.isString() && !node.stringValue().isEmpty();
    }
}
