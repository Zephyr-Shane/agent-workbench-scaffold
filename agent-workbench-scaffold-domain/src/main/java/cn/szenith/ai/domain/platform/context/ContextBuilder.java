package cn.szenith.ai.domain.platform.context;

import cn.szenith.ai.domain.platform.memory.ConversationState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 组装一次 run 的工作上下文（L1，ADR-007）。
 *
 * <p>只做「拼装 + 按预算裁剪」，不依赖任何模型 SDK：</p>
 * <ol>
 *   <li>系统指令与当前用户输入是必需项，永远保留；</li>
 *   <li>L2 会话状态（摘要 / 事实 / 待办）优先于历史轮次；</li>
 *   <li>历史轮次从新到旧填充，放不下就丢弃更早的；</li>
 *   <li>单条超长文本按字符截断，而不是整条丢弃。</li>
 * </ol>
 */
public class ContextBuilder {

    private final TokenEstimator estimator;

    public ContextBuilder() {
        this(TokenEstimator.heuristic());
    }

    public ContextBuilder(TokenEstimator estimator) {
        this.estimator = estimator == null ? TokenEstimator.heuristic() : estimator;
    }

    public ContextResult build(ContextRequest request) {
        int budget = request.getMaxTokens();
        boolean limited = budget > 0;
        int used = 0;
        List<String> dropped = new ArrayList<>();
        Map<String, Integer> sectionTokens = new LinkedHashMap<>();

        // 1. 必需项：系统指令 + 当前输入
        String system = safe(request.getSystemInstruction());
        String input = safe(request.getUserInput());
        used += estimator.estimate(system);
        used += estimator.estimate(input);
        sectionTokens.put("system", estimator.estimate(system));
        sectionTokens.put("input", estimator.estimate(input));

        // 2. L2 会话状态
        String stateBlock = renderState(request.getConversationState());
        if (!stateBlock.isEmpty()) {
            int cost = estimator.estimate(stateBlock);
            if (!limited || used + cost <= budget) {
                used += cost;
                sectionTokens.put("state", cost);
            } else {
                dropped.add("state");
                stateBlock = "";
            }
        }

        // 3. 历史轮次：从新到旧
        List<String> history = new ArrayList<>();
        List<String> turns = request.getHistoryNewestFirst() == null
                ? List.of() : request.getHistoryNewestFirst();
        int historyTokens = 0;
        for (int i = 0; i < turns.size(); i++) {
            String turn = safe(turns.get(i));
            if (turn.isBlank()) {
                continue;
            }
            int cost = estimator.estimate(turn);
            if (limited && used + cost > budget) {
                // 单条太长时按剩余预算截断，至少保留最新一条的开头
                int remaining = budget - used;
                if (history.isEmpty() && remaining > 0) {
                    String truncated = truncate(turn, remaining);
                    if (!truncated.isBlank()) {
                        history.add(truncated);
                        historyTokens += estimator.estimate(truncated);
                        used += estimator.estimate(truncated);
                    }
                }
                dropped.add("turn#" + i);
                continue;
            }
            history.add(turn);
            historyTokens += cost;
            used += cost;
        }
        if (!history.isEmpty()) {
            sectionTokens.put("history", historyTokens);
        }

        // 历史是按「新到旧」收集的，拼进 prompt 时恢复成「旧到新」
        List<String> ordered = new ArrayList<>(history);
        java.util.Collections.reverse(ordered);

        return ContextResult.builder()
                .systemInstruction(system)
                .userInput(input)
                .conversationStateBlock(stateBlock)
                .history(ordered)
                .estimatedTokens(used)
                .budgetTokens(budget)
                .sectionTokens(sectionTokens)
                .dropped(dropped)
                .build();
    }

    /**
     * 渲染成最终给模型的单段文本。顺序：系统指令 → 会话状态 → 历史 → 当前输入。
     */
    public String render(ContextResult result) {
        StringBuilder sb = new StringBuilder();
        if (!result.getSystemInstruction().isBlank()) {
            sb.append(result.getSystemInstruction()).append("\n\n");
        }
        if (!result.getConversationStateBlock().isBlank()) {
            sb.append(result.getConversationStateBlock()).append("\n\n");
        }
        for (String turn : result.getHistory()) {
            sb.append(turn).append('\n');
        }
        if (!result.getHistory().isEmpty()) {
            sb.append('\n');
        }
        sb.append(result.getUserInput());
        return sb.toString();
    }

    private String renderState(ConversationState state) {
        if (state == null || !state.hasContent()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("[会话状态]\n");
        if (state.getSummary() != null && !state.getSummary().isBlank()) {
            sb.append("- 摘要：").append(state.getSummary()).append('\n');
        }
        if (state.getFacts() != null && !state.getFacts().isEmpty()) {
            sb.append("- 事实：");
            boolean first = true;
            for (Map.Entry<String, String> entry : state.getFacts().entrySet()) {
                if (!first) {
                    sb.append("；");
                }
                sb.append(entry.getKey()).append('=').append(entry.getValue());
                first = false;
            }
            sb.append('\n');
        }
        if (state.getPendingTasks() != null && !state.getPendingTasks().isEmpty()) {
            sb.append("- 待办：").append(String.join("；", state.getPendingTasks())).append('\n');
        }
        if (state.getArtifacts() != null && !state.getArtifacts().isEmpty()) {
            sb.append("- 产物：");
            boolean first = true;
            for (Map.Entry<String, Map<String, Object>> entry : state.getArtifacts().entrySet()) {
                if (!first) {
                    sb.append("；");
                }
                sb.append(entry.getKey()).append(" v").append(entry.getValue().get("version"));
                first = false;
            }
            sb.append('\n');
        }
        if (state.getGraph() != null && !state.getGraph().isEmpty()) {
            sb.append("- 当前图：").append(renderGraph(state.getGraph())).append('\n');
        }
        return sb.toString().stripTrailing();
    }

    /**
     * 图模型只渲染成一行「id(label,shape) -> id」摘要，避免把整份 XML 塞进上下文。
     */
    @SuppressWarnings("unchecked")
    private String renderGraph(Map<String, Object> graph) {
        StringBuilder sb = new StringBuilder();
        Object nodes = graph.get("nodes");
        if (nodes instanceof List<?> list) {
            sb.append("节点 ");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    sb.append("，");
                }
                if (list.get(i) instanceof Map<?, ?> node) {
                    sb.append(node.get("id")).append('(').append(node.get("label")).append(')');
                }
            }
            sb.append("；");
        }
        Object edges = graph.get("edges");
        if (edges instanceof List<?> list && !list.isEmpty()) {
            sb.append("连线 ");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    sb.append("，");
                }
                if (list.get(i) instanceof Map<?, ?> edge) {
                    sb.append(edge.get("from")).append("->").append(edge.get("to"));
                    Object label = edge.get("label");
                    if (label != null && !String.valueOf(label).isBlank()) {
                        sb.append('[').append(label).append(']');
                    }
                }
            }
        }
        return sb.toString();
    }

    /**
     * 按 token 预算截断单条文本；按字符比例估算，末尾加省略标记（占 1 token）。
     */
    private String truncate(String text, int tokenBudget) {
        if (tokenBudget <= 0) {
            return "";
        }
        int totalTokens = estimator.estimate(text);
        if (totalTokens <= tokenBudget) {
            return text;
        }
        // 给省略号留 1 token
        int usable = Math.max(1, tokenBudget - 1);
        int keepChars = (int) Math.floor(text.length() * (usable / (double) totalTokens));
        keepChars = Math.max(1, Math.min(keepChars, text.length()));
        return text.substring(0, keepChars) + "…";
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
