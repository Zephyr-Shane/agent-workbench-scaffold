package cn.szenith.ai.domain.packs.drawio.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 语义图。重复出现的节点/连线按最后一个覆盖，保持首次出现的顺序，
 * 对应模型在 reviewer 阶段重复输出同一节点的情况。
 */
public class DiagramGraph {

    private final Map<String, DiagramNode> nodes = new LinkedHashMap<>();
    private final Map<String, DiagramEdge> edges = new LinkedHashMap<>();
    /** 模型给整张图起的简短标题；可能为空，前端会用用户指令兜底 */
    private String title;

    public void putNode(String id, String label, String shape) {
        if (id == null || id.isBlank()) {
            return;
        }
        DiagramNode existing = nodes.get(id);
        if (existing == null) {
            nodes.put(id, new DiagramNode(id, label == null ? id : label, shape));
        } else {
            existing.setLabel(label == null || label.isBlank() ? existing.getLabel() : label);
            existing.shapeIfAbsent(shape);
        }
    }

    public void putEdge(String id, String source, String target, String label) {
        if (source == null || target == null || source.isBlank() || target.isBlank()) {
            return;
        }
        String resolvedId = (id == null || id.isBlank()) ? "e-" + source + "-" + target : id;
        DiagramEdge edge = new DiagramEdge(resolvedId, source, target, label);
        edges.putIfAbsent(edge.dedupKey(), edge);
    }

    public Collection<DiagramNode> nodes() {
        return nodes.values();
    }

    public List<DiagramEdge> edges() {
        return new ArrayList<>(edges.values());
    }

    public DiagramNode node(String id) {
        return nodes.get(id);
    }

    public int nodeCount() {
        return nodes.size();
    }

    public int edgeCount() {
        return edges.size();
    }

    public boolean isEmpty() {
        return nodes.isEmpty();
    }

    public String getTitle() {
        return title;
    }

    public void putTitle(String title) {
        if (title != null && !title.isBlank()) {
            this.title = title.trim();
        }
    }
}
