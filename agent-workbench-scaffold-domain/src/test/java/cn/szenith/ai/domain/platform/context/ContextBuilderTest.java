package cn.szenith.ai.domain.platform.context;

import cn.szenith.ai.domain.platform.memory.ConversationState;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContextBuilderTest {

    private final ContextBuilder builder = new ContextBuilder();

    @Test
    void unlimitedBudgetKeepsEverything() {
        ContextResult result = builder.build(ContextRequest.builder()
                .systemInstruction("你是绘图助手")
                .userInput("画一个流程图")
                .conversationState(state())
                .historyNewestFirst(List.of("第二轮的问答", "第一轮的问答"))
                .maxTokens(0)
                .build());

        assertTrue(result.getDropped().isEmpty());
        assertEquals(2, result.getHistory().size());
        assertEquals("第一轮的问答", result.getHistory().get(0), "输出应按旧到新排列");
        assertTrue(result.getConversationStateBlock().contains("摘要"));
        assertTrue(builder.render(result).endsWith("画一个流程图"));
    }

    @Test
    void overBudgetDropsStateThenOldestHistory() {
        // 系统指令 + 输入约占 10 token，剩余预算只够一条历史
        ContextResult result = builder.build(ContextRequest.builder()
                .systemInstruction("sys")
                .userInput("input")
                .conversationState(state())
                .historyNewestFirst(List.of("newest turn content", "older turn content"))
                .maxTokens(12)
                .build());

        assertFalse(result.getDropped().isEmpty(), "应有内容被裁剪");
        assertTrue(result.getDropped().contains("state"), "会话状态优先被裁");
        assertEquals("", result.getConversationStateBlock());
        assertEquals(1, result.getHistory().size());
        assertEquals("newest turn content", result.getHistory().get(0), "保留最新一轮");
        assertTrue(result.getEstimatedTokens() <= 12);
    }

    @Test
    void singleLongTurnIsTruncatedNotDropped() {
        String longTurn = "x".repeat(4000);
        ContextResult result = builder.build(ContextRequest.builder()
                .userInput("input")
                .historyNewestFirst(List.of(longTurn))
                .maxTokens(200)
                .build());

        assertEquals(1, result.getHistory().size());
        assertTrue(result.getHistory().get(0).endsWith("…"));
        assertTrue(result.getEstimatedTokens() <= 200);
    }

    @Test
    void sectionTokensAreReported() {
        ContextResult result = builder.build(ContextRequest.builder()
                .systemInstruction("sys")
                .userInput("input")
                .conversationState(state())
                .historyNewestFirst(List.of("turn"))
                .maxTokens(0)
                .build());

        Map<String, Integer> sections = result.getSectionTokens();
        assertTrue(sections.containsKey("system"));
        assertTrue(sections.containsKey("input"));
        assertTrue(sections.containsKey("state"));
        assertTrue(sections.containsKey("history"));
        assertEquals(sections.values().stream().mapToInt(Integer::intValue).sum(),
                result.getEstimatedTokens());
    }

    @Test
    void renderPutsStateBeforeHistoryAndInputLast() {
        String rendered = builder.render(builder.build(ContextRequest.builder()
                .systemInstruction("SYS")
                .userInput("INPUT")
                .conversationState(state())
                .historyNewestFirst(List.of("TURN"))
                .maxTokens(0)
                .build()));

        assertTrue(rendered.indexOf("SYS") < rendered.indexOf("[会话状态]"));
        assertTrue(rendered.indexOf("[会话状态]") < rendered.indexOf("TURN"));
        assertTrue(rendered.indexOf("TURN") < rendered.indexOf("INPUT"));
    }

    @Test
    void tokenEstimatorCountsCjkAndAsciiDifferently() {
        TokenEstimator estimator = TokenEstimator.heuristic();
        assertEquals(5, estimator.estimate("中文四个字"));
        assertEquals(1, estimator.estimate("abcd"));
        assertEquals(0, estimator.estimate(""));
        assertEquals(0, estimator.estimate(null));
    }

    private ConversationState state() {
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("图表类型", "流程图");
        Map<String, Map<String, Object>> artifacts = new LinkedHashMap<>();
        artifacts.put("drawio_xml", Map.of("version", 2, "nodeCount", 4));
        return ConversationState.builder()
                .summary("用户要画下单流程")
                .facts(facts)
                .pendingTasks(List.of("补充审批人"))
                .artifacts(artifacts)
                .lastSeq(12)
                .build();
    }
}
