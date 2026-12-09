package cn.szenith.ai.domain.packs.drawio.model;

import lombok.Data;

/**
 * 语义图节点。坐标由服务端布局决定，模型只负责 id / label / shape。
 */
@Data
public class DiagramNode {

    private final String id;
    private String label;
    private String shape;
    private int x;
    private int y;
    private int width = 160;
    private int height = 70;

    public DiagramNode(String id, String label, String shape) {
        this.id = id;
        this.label = label;
        this.shape = normalizeShape(shape);
    }

    public void shapeIfAbsent(String candidate) {
        if ((shape == null || shape.isBlank() || "rounded".equals(shape)) && candidate != null) {
            this.shape = normalizeShape(candidate);
        }
    }

    public static String normalizeShape(String shape) {
        if (shape == null) {
            return "rounded";
        }
        return switch (shape.trim().toLowerCase()) {
            case "rect", "rectangle", "box" -> "rect";
            case "diamond", "rhombus", "decision" -> "diamond";
            case "ellipse", "circle", "oval" -> "ellipse";
            case "cylinder", "database", "db" -> "cylinder";
            case "note", "document" -> "note";
            default -> "rounded";
        };
    }
}
