package cn.szenith.ai.domain.platform.memory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 {@code state.delta} 事件合并进 {@link ConversationState}。
 *
 * <p>约定（与 runtime 适配器一致）：</p>
 * <pre>
 * {"summary":"...", "facts":{"k":"v"}, "pendingTasks":["a"], "artifacts":{"drawio_xml":{...}}}
 * </pre>
 * <ul>
 *   <li>{@code summary}：整体覆盖（模型给的是「到目前为止」的摘要）；</li>
 *   <li>{@code facts}：按键覆盖；</li>
 *   <li>{@code pendingTasks}：整体覆盖（清空待办要显式给空数组）；</li>
 *   <li>{@code artifacts}：按键覆盖。</li>
 * </ul>
 *
 * <p>合并是幂等的：同一 seq 重复应用结果一致，便于事件重放。</p>
 */
public final class ConversationStateMerger {

    private ConversationStateMerger() {
    }

    @SuppressWarnings("unchecked")
    public static ConversationState merge(ConversationState current, long seq, Map<String, Object> delta) {
        ConversationState state = current == null ? ConversationState.empty() : current;
        if (delta == null || delta.isEmpty()) {
            state.setLastSeq(Math.max(state.getLastSeq(), seq));
            return state;
        }
        if (state.getFacts() == null) {
            state.setFacts(new LinkedHashMap<>());
        }
        if (state.getArtifacts() == null) {
            state.setArtifacts(new LinkedHashMap<>());
        }
        if (state.getPendingTasks() == null) {
            state.setPendingTasks(new ArrayList<>());
        }

        Object summary = delta.get("summary");
        if (summary instanceof String text) {
            state.setSummary(text);
        }

        Object facts = delta.get("facts");
        if (facts instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() == null) {
                    continue;
                }
                state.getFacts().put(String.valueOf(entry.getKey()),
                        entry.getValue() == null ? "" : String.valueOf(entry.getValue()));
            }
        }

        Object pending = delta.get("pendingTasks");
        if (pending instanceof List<?> list) {
            List<String> tasks = new ArrayList<>();
            for (Object item : list) {
                if (item != null) {
                    tasks.add(String.valueOf(item));
                }
            }
            state.setPendingTasks(tasks);
        }

        Object artifacts = delta.get("artifacts");
        if (artifacts instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() == null || !(entry.getValue() instanceof Map<?, ?> value)) {
                    continue;
                }
                Map<String, Object> normalized = new LinkedHashMap<>();
                for (Map.Entry<?, ?> inner : value.entrySet()) {
                    if (inner.getKey() != null) {
                        normalized.put(String.valueOf(inner.getKey()), inner.getValue());
                    }
                }
                state.getArtifacts().put(String.valueOf(entry.getKey()), normalized);
            }
        }

        Object graph = delta.get("graph");
        if (graph instanceof Map<?, ?> map) {
            state.setGraph(normalizeMap(map));
        }

        state.setLastSeq(Math.max(state.getLastSeq(), seq));
        state.setUpdatedAt(System.currentTimeMillis());
        return state;
    }

    private static Map<String, Object> normalizeMap(Map<?, ?> map) {
        Map<String, Object> normalized = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() != null) {
                normalized.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        return normalized;
    }
}
