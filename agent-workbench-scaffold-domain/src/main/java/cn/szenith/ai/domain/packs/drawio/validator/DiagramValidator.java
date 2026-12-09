package cn.szenith.ai.domain.packs.drawio.validator;

import cn.szenith.ai.domain.packs.drawio.model.DiagramEdge;
import cn.szenith.ai.domain.packs.drawio.model.DiagramGraph;
import cn.szenith.ai.domain.packs.drawio.model.DiagramNode;

/**
 * INV-06：模型输出必须先通过结构校验，才允许生成 XML。
 */
public class DiagramValidator {

    private static final int MAX_NODES = 200;
    private static final int MAX_EDGES = 500;
    private static final int MAX_LABEL_LENGTH = 500;

    public void validate(DiagramGraph graph) {
        if (graph == null || graph.isEmpty()) {
            throw new DiagramValidationException("EMPTY_GRAPH", "没有解析到任何图节点");
        }
        if (graph.nodeCount() > MAX_NODES) {
            throw new DiagramValidationException("TOO_MANY_NODES", "节点数量超过上限 " + MAX_NODES);
        }
        if (graph.edgeCount() > MAX_EDGES) {
            throw new DiagramValidationException("TOO_MANY_EDGES", "连线数量超过上限 " + MAX_EDGES);
        }
        for (DiagramNode node : graph.nodes()) {
            if (node.getId() == null || node.getId().isBlank()) {
                throw new DiagramValidationException("BLANK_NODE_ID", "存在空节点 id");
            }
            if ("0".equals(node.getId()) || "1".equals(node.getId())) {
                throw new DiagramValidationException("RESERVED_NODE_ID", "节点 id 不能使用 0 或 1");
            }
            if (node.getLabel() != null && node.getLabel().length() > MAX_LABEL_LENGTH) {
                throw new DiagramValidationException("LABEL_TOO_LONG", "节点 " + node.getId() + " 的标签过长");
            }
        }
        for (DiagramEdge edge : graph.edges()) {
            DiagramNode source = graph.node(edge.getSource());
            DiagramNode target = graph.node(edge.getTarget());
            if (source == null) {
                throw new DiagramValidationException("DANGLING_EDGE",
                        "连线 " + edge.getId() + " 的起点不存在：" + edge.getSource());
            }
            if (target == null) {
                throw new DiagramValidationException("DANGLING_EDGE",
                        "连线 " + edge.getId() + " 的终点不存在：" + edge.getTarget());
            }
            if (edge.getSource().equals(edge.getTarget())) {
                throw new DiagramValidationException("SELF_LOOP", "连线 " + edge.getId() + " 是自环");
            }
        }
    }
}
