package cn.szenith.ai.domain.packs.drawio.layout;

import cn.szenith.ai.domain.packs.drawio.model.DiagramEdge;
import cn.szenith.ai.domain.packs.drawio.model.DiagramGraph;
import cn.szenith.ai.domain.packs.drawio.model.DiagramNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 确定性分层布局：同输入必然得到同坐标，且节点之间保持固定间距。
 *
 * <p>按最长路径分层，层内按首次出现顺序纵向排列；环上的节点统一放到最后一层。</p>
 */
public class DiagramLayout {

    private static final int ORIGIN_X = 80;
    private static final int ORIGIN_Y = 80;
    private static final int COLUMN_GAP = 280;
    private static final int ROW_GAP = 140;

    public void apply(DiagramGraph graph) {
        List<DiagramNode> nodes = new ArrayList<>(graph.nodes());
        Map<String, Integer> indegree = new HashMap<>();
        Map<String, List<String>> outgoing = new LinkedHashMap<>();
        for (DiagramNode node : nodes) {
            indegree.put(node.getId(), 0);
            outgoing.put(node.getId(), new ArrayList<>());
        }
        for (DiagramEdge edge : graph.edges()) {
            indegree.merge(edge.getTarget(), 1, Integer::sum);
            outgoing.get(edge.getSource()).add(edge.getTarget());
        }

        Map<String, Integer> rank = new HashMap<>();
        Deque<String> queue = new ArrayDeque<>();
        for (DiagramNode node : nodes) {
            if (indegree.get(node.getId()) == 0) {
                rank.put(node.getId(), 0);
                queue.add(node.getId());
            }
        }
        while (!queue.isEmpty()) {
            String current = queue.poll();
            int currentRank = rank.getOrDefault(current, 0);
            for (String next : outgoing.get(current)) {
                rank.merge(next, currentRank + 1, Math::max);
                int remaining = indegree.merge(next, -1, Integer::sum);
                if (remaining == 0) {
                    queue.add(next);
                }
            }
        }

        int maxRank = rank.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        for (DiagramNode node : nodes) {
            rank.putIfAbsent(node.getId(), maxRank + 1);
        }

        Map<Integer, List<DiagramNode>> columns = new LinkedHashMap<>();
        for (DiagramNode node : nodes) {
            columns.computeIfAbsent(rank.get(node.getId()), k -> new ArrayList<>()).add(node);
        }
        columns.forEach((columnRank, columnNodes) -> {
            for (int i = 0; i < columnNodes.size(); i++) {
                DiagramNode node = columnNodes.get(i);
                node.setX(ORIGIN_X + columnRank * COLUMN_GAP);
                node.setY(ORIGIN_Y + i * ROW_GAP);
            }
        });
    }
}
