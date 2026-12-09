package cn.szenith.ai.domain.agent.service.armory.matter.patch;

import com.google.adk.models.LlmResponse;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentResponseUsageMetadata;
import com.google.genai.types.Part;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回归：第五轮反馈——「继续任务」时 Agent 失忆并重新画图。
 *
 * <p>根因是流式适配器只把每个分片原样发出去，从不补发「聚合后的最终事件」。
 * ADK 的规则是 partial=true 的分片不落库，只有非 partial 的最终事件才写进 session
 * 与 outputKey。没有聚合事件 → session 里 assistant 消息永远为空 → 下一轮读不到上文。</p>
 *
 * <p>本测试直接驱动纯逻辑的 {@link MySpringAI.StreamAggregation}，验证：分片必须是
 * partial，最终必须产出一个 partial=false 且携带完整文本的聚合事件。</p>
 */
class StreamAggregationTest {

    private static LlmResponse textPart(String text) {
        return LlmResponse.builder()
                .content(Content.builder().role("model").parts(Part.builder().text(text).build()).build())
                .build();
    }

    private static LlmResponse finishWithUsage(int promptTokens, int candidatesTokens) {
        return LlmResponse.builder()
                .finishReason(new com.google.genai.types.FinishReason("STOP"))
                .usageMetadata(
                        GenerateContentResponseUsageMetadata.builder()
                                .promptTokenCount(promptTokens)
                                .candidatesTokenCount(candidatesTokens)
                                .totalTokenCount(promptTokens + candidatesTokens)
                                .build())
                .build();
    }

    private static List<LlmResponse> run(List<LlmResponse> chunks) {
        MySpringAI.StreamAggregation aggregation = new MySpringAI.StreamAggregation();
        List<LlmResponse> out = new ArrayList<>();
        for (LlmResponse chunk : chunks) {
            out.addAll(aggregation.accept(chunk).toList().blockingGet());
        }
        out.addAll(aggregation.aggregatedResponse().toList().blockingGet());
        return out;
    }

    @Test
    void streamedChunksMustProducePersistableAggregate() {
        List<LlmResponse> responses =
                run(List.of(textPart("电商是"), textPart("电子商务的简称。"), finishWithUsage(120, 45)));

        assertTrue(responses.size() >= 2, "应至少包含流式分片和聚合事件");

        LlmResponse aggregate = responses.get(responses.size() - 1);
        assertFalse(
                aggregate.partial().orElse(false),
                "聚合事件必须是 partial=false，否则 ADK 不会落库、也不会写 outputKey");
        assertTrue(aggregate.turnComplete().orElse(false), "聚合事件应标记 turnComplete");

        String text =
                aggregate
                        .content()
                        .flatMap(Content::parts)
                        .orElse(List.of())
                        .stream()
                        .map(p -> p.text().orElse(""))
                        .reduce("", String::concat);
        assertEquals("电商是电子商务的简称。", text, "聚合事件必须携带完整文本");

        assertTrue(aggregate.usageMetadata().isPresent(), "聚合事件应携带 usageMetadata");
        assertEquals(120, aggregate.usageMetadata().get().promptTokenCount().orElse(0));
        assertTrue(aggregate.finishReason().isPresent(), "聚合事件应携带 finishReason");

        // 所有分片都必须是 partial=true（不落库，只做打字机效果）
        responses
                .subList(0, responses.size() - 1)
                .forEach(r -> assertTrue(r.partial().orElse(false), "流式分片应标记 partial=true"));
    }

    @Test
    void adjacentTextMergesIntoOnePart() {
        List<LlmResponse> responses = run(List.of(textPart("A"), textPart("B"), textPart("C")));
        LlmResponse aggregate = responses.get(responses.size() - 1);
        List<Part> parts = aggregate.content().flatMap(Content::parts).orElse(List.of());
        assertEquals(1, parts.size(), "相邻文本应合并成一个 part");
        assertEquals("ABC", parts.get(0).text().orElse(""));
    }

    @Test
    void emptyStreamProducesNoAggregate() {
        List<LlmResponse> responses = run(List.of());
        assertTrue(responses.isEmpty(), "没有收到任何分片时不应凭空造一个聚合事件");
    }
}
