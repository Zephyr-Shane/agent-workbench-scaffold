package cn.szenith.ai.domain.platform.memory;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConversationStateMergerTest {

    @Test
    void mergesSummaryFactsAndPendingTasks() {
        ConversationState state = ConversationStateMerger.merge(null, 3, Map.of(
                "summary", "用户要画下单流程",
                "facts", Map.of("图表类型", "流程图"),
                "pendingTasks", List.of("补充审批人")));

        assertEquals("用户要画下单流程", state.getSummary());
        assertEquals("流程图", state.getFacts().get("图表类型"));
        assertEquals(List.of("补充审批人"), state.getPendingTasks());
        assertEquals(3, state.getLastSeq());
    }

    @Test
    void laterDeltaOverridesSummaryAndClearsPendingTasks() {
        ConversationState state = ConversationStateMerger.merge(null, 1, Map.of(
                "summary", "旧摘要",
                "facts", Map.of("语言", "中文"),
                "pendingTasks", List.of("a", "b")));

        state = ConversationStateMerger.merge(state, 2, Map.of(
                "summary", "新摘要",
                "facts", Map.of("语言", "英文"),
                "pendingTasks", List.of()));

        assertEquals("新摘要", state.getSummary());
        assertEquals("英文", state.getFacts().get("语言"), "同名事实应覆盖");
        assertTrue(state.getPendingTasks().isEmpty(), "空数组表示清空待办");
        assertEquals(2, state.getLastSeq());
    }

    @Test
    void artifactFactsMergeByType() {
        ConversationState state = ConversationStateMerger.merge(null, 1, Map.of(
                "artifacts", Map.of("drawio_xml", Map.of("version", 1, "nodeCount", 4))));

        state = ConversationStateMerger.merge(state, 2, Map.of(
                "artifacts", Map.of("drawio_xml", Map.of("version", 2, "nodeCount", 6))));

        assertEquals(2, state.getArtifacts().get("drawio_xml").get("version"));
        assertEquals(6, state.getArtifacts().get("drawio_xml").get("nodeCount"));
    }

    @Test
    void replayingSameDeltaIsIdempotent() {
        Map<String, Object> delta = Map.of("summary", "s", "facts", Map.of("k", "v"));
        ConversationState once = ConversationStateMerger.merge(null, 5, delta);
        ConversationState twice = ConversationStateMerger.merge(once, 5, delta);

        assertEquals(once.getSummary(), twice.getSummary());
        assertEquals(once.getFacts(), twice.getFacts());
        assertEquals(5, twice.getLastSeq());
    }

    @Test
    void emptyStateIsEmptyAndNullDeltaKeepsLastSeq() {
        assertFalse(ConversationState.empty().hasContent());
        ConversationState state = ConversationStateMerger.merge(ConversationState.empty(), 7, Map.of());
        assertEquals(7, state.getLastSeq());
        assertFalse(state.hasContent());
    }

    @Test
    void unknownFieldsAreIgnored() {
        ConversationState state = ConversationStateMerger.merge(null, 1, Map.of("unknown", "x"));
        assertFalse(state.getSummary() == null);
        assertEquals("", state.getSummary());
    }
}
