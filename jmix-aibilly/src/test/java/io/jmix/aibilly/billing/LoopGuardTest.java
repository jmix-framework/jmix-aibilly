package io.jmix.aibilly.billing;

import io.jmix.aibilly.proxy.LoopGuard;
import io.jmix.aibilly.proxy.ProxyEndpoint.ApiStyle;
import io.jmix.aibilly.proxy.UsageExtractor;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The answer-loop guard: fires on a synthetic repeating stream, stays quiet on a normal answer
 * with repeated code lines, ignores reasoning deltas, and ends a cut-off stream with the proper
 * finish events in both wire formats.
 */
class LoopGuardTest {

    private static final JsonMapper MAPPER = JsonMapper.shared();
    private static final String PASSAGE = "The service retries the request and logs the failure, then it "
            + "re-reads the configuration from the database and starts over with the same parameters. ";

    private static String openAiChunk(String field, String text) {
        return "data: " + MAPPER.writeValueAsString(MAPPER.createObjectNode()
                .put("id", "chatcmpl-7").put("object", "chat.completion.chunk").put("created", 1700000000L)
                .put("model", "local-model").set("choices", MAPPER.createArrayNode().add(
                        MAPPER.createObjectNode().put("index", 0).set("delta",
                                MAPPER.createObjectNode().put(field, text))))) + "\n\n";
    }

    private static String anthropicDelta(String type, String field, String text) {
        return "event: content_block_delta\ndata: " + MAPPER.writeValueAsString(MAPPER.createObjectNode()
                .put("type", "content_block_delta").put("index", 0).set("delta",
                        MAPPER.createObjectNode().put("type", type).put(field, text))) + "\n\n";
    }

    /** Splits text into token-sized pieces, as a model streams it. */
    private static List<String> pieces(String text) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < text.length(); i += 7) {
            out.add(text.substring(i, Math.min(text.length(), i + 7)));
        }
        return out;
    }

    private static List<JsonNode> dataEvents(String sse) {
        List<JsonNode> events = new ArrayList<>();
        for (String line : sse.split("\n")) {
            if (line.startsWith("data: ") && !line.equals("data: [DONE]")) {
                events.add(MAPPER.readTree(line.substring(6)));
            }
        }
        return events;
    }

    @Test
    void guardFiresWhenTheTailRepeatedKTimes() {
        LoopGuard guard = new LoopGuard(400, 3);
        boolean fired = false;
        int fed = 0;
        while (!fired && fed < 20_000) {
            for (String piece : pieces(PASSAGE)) {
                fed += piece.length();
                fired = guard.append(piece);
                if (fired) {
                    break;
                }
            }
        }
        assertThat(fired).isTrue();
        // N * (K + 1) characters at the least, and soon after that
        assertThat(fed).isBetween(1600, 2600);
    }

    @Test
    void guardStaysQuietOnRepeatedCodeLinesBelowTheThreshold() {
        StringBuilder answer = new StringBuilder("Here is the mapper:\n```java\n");
        for (int i = 0; i < 60; i++) {
            answer.append("    dto.setField").append(i).append("(entity.getField").append(i).append("());\n");
            answer.append("    }\n");                        // short lines repeat verbatim
            answer.append("    // TODO: validate input before saving\n");
        }
        answer.append("```\nEach setter copies one property; the TODO lines are placeholders.\n");
        LoopGuard guard = new LoopGuard(400, 3);

        for (String piece : pieces(answer.toString())) {
            assertThat(guard.append(piece)).isFalse();
        }
    }

    @Test
    void openAiLoopIsCutAndFinishedWithLengthAndDone() {
        StringBuilder stream = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            for (String piece : pieces(PASSAGE)) {
                stream.append(openAiChunk("content", piece));
            }
        }
        byte[] bytes = stream.toString().getBytes(StandardCharsets.UTF_8);
        UsageExtractor extractor = new UsageExtractor(ApiStyle.OPENAI, true, false, new LoopGuard(400, 3));

        int cut = extractor.acceptUntilLoop(bytes, 0, bytes.length);

        assertThat(cut).isPositive().isLessThan(bytes.length);
        assertThat(extractor.loopDetected()).isTrue();
        String relayed = new String(bytes, 0, cut, StandardCharsets.UTF_8)
                + new String(extractor.loopFinishEvents(), StandardCharsets.UTF_8);
        assertThat(relayed).endsWith("data: [DONE]\n\n");
        List<JsonNode> events = dataEvents(relayed);
        JsonNode last = events.getLast();
        assertThat(last.path("choices").get(0).path("finish_reason").asString()).isEqualTo("length");
        assertThat(last.path("id").asString()).isEqualTo("chatcmpl-7");
        assertThat(last.path("model").asString()).isEqualTo("local-model");
        // every relayed event is still well-formed JSON — the cut fell on an event boundary
        assertThat(events).allSatisfy(e -> assertThat(e.isObject()).isTrue());
        assertThat(extractor.finish().completionTokens()).isGreaterThan(0);
    }

    @Test
    void reasoningDeltasAreNotLoopChecked() {
        StringBuilder stream = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            for (String piece : pieces(PASSAGE)) {
                stream.append(openAiChunk("reasoning_content", piece));
            }
        }
        stream.append(openAiChunk("content", "Done."));
        byte[] bytes = stream.toString().getBytes(StandardCharsets.UTF_8);
        UsageExtractor extractor = new UsageExtractor(ApiStyle.OPENAI, true, false, new LoopGuard(400, 3));

        assertThat(extractor.acceptUntilLoop(bytes, 0, bytes.length)).isEqualTo(-1);
        assertThat(extractor.loopDetected()).isFalse();
    }

    @Test
    void anthropicLoopIsFinishedWithMaxTokensAndMessageStop() {
        StringBuilder stream = new StringBuilder("""
                event: message_start
                data: {"type":"message_start","message":{"id":"m1","model":"local-model","usage":{"input_tokens":50,"output_tokens":1}}}

                event: content_block_start
                data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}

                """);
        for (int i = 0; i < 40; i++) {
            for (String piece : pieces(PASSAGE)) {
                stream.append(anthropicDelta("text_delta", "text", piece));
            }
        }
        byte[] bytes = stream.toString().getBytes(StandardCharsets.UTF_8);
        UsageExtractor extractor = new UsageExtractor(ApiStyle.ANTHROPIC, true, false, new LoopGuard(400, 3));
        // fed in small slices, as the network delivers it
        int cut = -1;
        for (int i = 0; i < bytes.length && cut < 0; i += 100) {
            cut = extractor.acceptUntilLoop(bytes, i, Math.min(100, bytes.length - i));
        }

        assertThat(cut).isPositive();
        String finish = new String(extractor.loopFinishEvents(), StandardCharsets.UTF_8);
        assertThat(finish).startsWith("\nevent: content_block_stop\n");
        List<JsonNode> events = dataEvents(finish);
        assertThat(events).extracting(e -> e.path("type").asString())
                .containsExactly("content_block_stop", "message_delta", "message_stop");
        assertThat(events.get(1).path("delta").path("stop_reason").asString()).isEqualTo("max_tokens");
        assertThat(events.get(1).path("usage").path("output_tokens").asLong()).isPositive();
        assertThat(extractor.finish().promptTokens()).isEqualTo(50);
    }

    @Test
    void anthropicThinkingDeltasAreNotLoopChecked() {
        StringBuilder stream = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            for (String piece : pieces(PASSAGE)) {
                stream.append(anthropicDelta("thinking_delta", "thinking", piece));
            }
        }
        byte[] bytes = stream.toString().getBytes(StandardCharsets.UTF_8);
        UsageExtractor extractor = new UsageExtractor(ApiStyle.ANTHROPIC, true, false, new LoopGuard(400, 3));

        assertThat(extractor.acceptUntilLoop(bytes, 0, bytes.length)).isEqualTo(-1);
    }
}
