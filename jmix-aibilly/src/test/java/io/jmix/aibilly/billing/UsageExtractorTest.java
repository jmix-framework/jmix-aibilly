package io.jmix.aibilly.billing;

import io.jmix.aibilly.proxy.ProxyEndpoint.ApiStyle;
import io.jmix.aibilly.proxy.UsageExtractor;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Token usage read from upstream responses as they stream past: OpenAI and Anthropic SSE
 * formats (whole, split at arbitrary bytes, and cut off mid-way) and non-streamed bodies.
 */
class UsageExtractorTest {

    private static final String OPENAI_STREAM = """
            data: {"id":"c1","object":"chat.completion.chunk","model":"local-coder","choices":[{"index":0,"delta":{"role":"assistant","content":""}}]}

            data: {"id":"c1","object":"chat.completion.chunk","model":"local-coder","choices":[{"index":0,"delta":{"content":"Hel"}}]}

            data: {"id":"c1","object":"chat.completion.chunk","model":"local-coder","choices":[{"index":0,"delta":{"content":"lo – привет"}}]}

            data: {"id":"c1","object":"chat.completion.chunk","model":"local-coder","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

            data: {"id":"c1","object":"chat.completion.chunk","model":"local-coder","choices":[],"usage":{"prompt_tokens":1234,"completion_tokens":56,"total_tokens":1290}}

            data: [DONE]

            """;

    private static final String ANTHROPIC_STREAM = """
            event: message_start
            data: {"type":"message_start","message":{"id":"m1","type":"message","role":"assistant","model":"local-claude","content":[],"usage":{"input_tokens":300,"cache_read_input_tokens":20,"output_tokens":1}}}

            event: content_block_start
            data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}

            event: ping
            data: {"type":"ping"}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hi"}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":" there"}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"!"}}

            event: content_block_stop
            data: {"type":"content_block_stop","index":0}

            event: message_delta
            data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":42}}

            event: message_stop
            data: {"type":"message_stop"}

            """;

    private static UsageExtractor.Usage feedWhole(ApiStyle style, boolean streamed, String body) {
        UsageExtractor extractor = new UsageExtractor(style, streamed);
        extractor.accept(body.getBytes(StandardCharsets.UTF_8));
        return extractor.finish();
    }

    private static UsageExtractor.Usage feedInSlices(ApiStyle style, String body, int sliceSize) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        UsageExtractor extractor = new UsageExtractor(style, true);
        for (int i = 0; i < bytes.length; i += sliceSize) {
            extractor.accept(bytes, i, Math.min(sliceSize, bytes.length - i));
        }
        return extractor.finish();
    }

    @Test
    void openAiStreamTakesTheFinalUsageChunk() {
        UsageExtractor.Usage usage = feedWhole(ApiStyle.OPENAI, true, OPENAI_STREAM);

        assertThat(usage.promptTokens()).isEqualTo(1234);
        assertThat(usage.completionTokens()).isEqualTo(56);
        assertThat(usage.reported()).isTrue();
        assertThat(usage.model()).isEqualTo("local-coder");
    }

    @Test
    void openAiStreamSplitAtEveryByteBoundaryGivesTheSameResult() {
        // 1-byte slices also split the multi-byte UTF-8 characters in the content
        for (int slice : new int[]{1, 2, 3, 7, 64}) {
            UsageExtractor.Usage usage = feedInSlices(ApiStyle.OPENAI, OPENAI_STREAM, slice);
            assertThat(usage.promptTokens()).as("slice %d", slice).isEqualTo(1234);
            assertThat(usage.completionTokens()).as("slice %d", slice).isEqualTo(56);
            assertThat(usage.reported()).isTrue();
        }
    }

    @Test
    void openAiStreamCutOffBeforeUsageEstimatesCompletionFromContentDeltas() {
        String cut = OPENAI_STREAM.substring(0, OPENAI_STREAM.indexOf("\"finish_reason\"") - 40);

        UsageExtractor.Usage usage = feedWhole(ApiStyle.OPENAI, true, cut);

        assertThat(usage.reported()).isFalse();
        assertThat(usage.promptTokens()).isZero();
        assertThat(usage.completionTokens()).isEqualTo(2); // "Hel" and "lo – привет"
        assertThat(usage.model()).isEqualTo("local-coder");
    }

    @Test
    void openAiStreamCutMidLineIgnoresTheTornLine() {
        String cut = OPENAI_STREAM.substring(0, OPENAI_STREAM.indexOf("\"usage\"") + 12);

        UsageExtractor.Usage usage = feedWhole(ApiStyle.OPENAI, true, cut);

        assertThat(usage.reported()).isFalse();
        assertThat(usage.completionTokens()).isEqualTo(2);
    }

    @Test
    void anthropicStreamReadsInputFromMessageStartAndOutputFromMessageDelta() {
        UsageExtractor.Usage usage = feedInSlices(ApiStyle.ANTHROPIC, ANTHROPIC_STREAM, 5);

        assertThat(usage.promptTokens()).isEqualTo(320); // input + cache-read input
        assertThat(usage.completionTokens()).isEqualTo(42);
        assertThat(usage.reported()).isTrue();
        assertThat(usage.model()).isEqualTo("local-claude");
    }

    @Test
    void anthropicStreamCutOffKeepsInputAndEstimatesOutput() {
        String cut = ANTHROPIC_STREAM.substring(0, ANTHROPIC_STREAM.indexOf("event: content_block_stop"));

        UsageExtractor.Usage usage = feedWhole(ApiStyle.ANTHROPIC, true, cut);

        assertThat(usage.reported()).isFalse();
        assertThat(usage.promptTokens()).isEqualTo(320);
        assertThat(usage.completionTokens()).isEqualTo(3); // three content_block_delta events
    }

    @Test
    void nonStreamedOpenAiBody() {
        UsageExtractor.Usage usage = feedWhole(ApiStyle.OPENAI, false, """
                {"id":"x","object":"chat.completion","model":"local-coder","choices":[{"message":{"role":"assistant","content":"ok"}}],
                 "usage":{"prompt_tokens":10,"completion_tokens":3,"total_tokens":13}}""");

        assertThat(usage).isEqualTo(new UsageExtractor.Usage("local-coder", 10, 3, true));
    }

    @Test
    void nonStreamedAnthropicBody() {
        UsageExtractor.Usage usage = feedWhole(ApiStyle.ANTHROPIC, false, """
                {"id":"m","type":"message","model":"local-claude","content":[{"type":"text","text":"ok"}],
                 "usage":{"input_tokens":11,"output_tokens":4}}""");

        assertThat(usage).isEqualTo(new UsageExtractor.Usage("local-claude", 11, 4, true));
    }

    @Test
    void errorBodyYieldsNoUsage() {
        UsageExtractor.Usage usage = feedWhole(ApiStyle.OPENAI, false,
                "{\"error\":{\"message\":\"context too long\",\"type\":\"invalid_request_error\"}}");

        assertThat(usage).isEqualTo(new UsageExtractor.Usage(null, 0, 0, false));
    }

    @Test
    void crLfLineEndingsAreAccepted() {
        String crlf = OPENAI_STREAM.replace("\n", "\r\n");
        UsageExtractor.Usage usage = feedInSlices(ApiStyle.OPENAI, crlf, 9);

        assertThat(usage.promptTokens()).isEqualTo(1234);
        assertThat(usage.completionTokens()).isEqualTo(56);
    }
}
