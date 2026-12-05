package io.jmix.aibilly.proxy;

import io.jmix.aibilly.service.gateway.ContentFilter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Response-side content filter (redaction only) for external providers. An SSE stream is
 * rewritten line by line — each complete {@code data:} line whose JSON contains a match is
 * re-serialized with the match replaced, everything else passes byte-for-byte, and a partial
 * line is held back until its newline arrives (so the relay still streams, one line behind at
 * most). A non-streamed body is buffered and rewritten once at the end. A match split across two
 * stream events is not seen — documented limitation.
 */
final class ResponseRedactor {

    private static final JsonMapper MAPPER = JsonMapper.shared();

    private final ContentFilter filter;
    private final boolean eventStream;
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    private final Map<String, Integer> hits = new HashMap<>();

    ResponseRedactor(ContentFilter filter, boolean eventStream) {
        this.filter = filter;
        this.eventStream = eventStream;
    }

    /**
     * @param bytes  source
     * @param offset start
     * @param length count
     * @return the bytes to forward now
     */
    byte[] process(byte[] bytes, int offset, int length) {
        if (!eventStream) {
            pending.write(bytes, offset, length);
            return new byte[0];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(length + 64);
        int lineStart = offset;
        for (int i = offset; i < offset + length; i++) {
            if (bytes[i] == '\n') {
                pending.write(bytes, lineStart, i + 1 - lineStart);
                out.writeBytes(transformLine(pending.toByteArray()));
                pending.reset();
                lineStart = i + 1;
            }
        }
        pending.write(bytes, lineStart, offset + length - lineStart);
        return out.toByteArray();
    }

    /**
     * @return whatever is held back, rewritten; call once at the end
     */
    byte[] flush() {
        byte[] rest = pending.toByteArray();
        pending.reset();
        if (rest.length == 0) {
            return rest;
        }
        if (eventStream) {
            return transformLine(rest);
        }
        try {
            JsonNode body = MAPPER.readTree(rest);
            ContentFilter.Outcome outcome = filter.filterResponse(body);
            outcome.hits().forEach((rule, n) -> hits.merge(rule, n, Integer::sum));
            return outcome.changed() ? MAPPER.writeValueAsBytes(body) : rest;
        } catch (JacksonException e) {
            String text = new String(rest, StandardCharsets.UTF_8);
            String redacted = filter.redactText(text);
            return redacted.equals(text) ? rest : redacted.getBytes(StandardCharsets.UTF_8);
        }
    }

    /**
     * @return redactions per rule code so far
     */
    Map<String, Integer> hits() {
        return hits;
    }

    private byte[] transformLine(byte[] line) {
        String text = new String(line, StandardCharsets.UTF_8);
        if (!text.startsWith("data:")) {
            return line;
        }
        String payload = text.substring(5).strip();
        if (payload.isEmpty() || "[DONE]".equals(payload)) {
            return line;
        }
        try {
            JsonNode event = MAPPER.readTree(payload);
            ContentFilter.Outcome outcome = filter.filterResponse(event);
            if (!outcome.changed()) {
                return line;
            }
            outcome.hits().forEach((rule, n) -> hits.merge(rule, n, Integer::sum));
            String ending = text.endsWith("\r\n") ? "\r\n" : text.endsWith("\n") ? "\n" : "";
            return ("data: " + MAPPER.writeValueAsString(event) + ending).getBytes(StandardCharsets.UTF_8);
        } catch (JacksonException e) {
            return line;
        }
    }
}
