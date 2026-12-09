package cn.szenith.ai.domain.packs.drawio.render;

import cn.szenith.ai.domain.packs.drawio.model.DiagramEdge;
import cn.szenith.ai.domain.packs.drawio.model.DiagramGraph;
import cn.szenith.ai.domain.packs.drawio.model.DiagramNode;

/**
 * 服务端生成 Draw.io XML。模型只产出语义图，XML 由这里唯一生成，避免残缺标签。
 */
public class DrawioXmlWriter {

    public String write(DiagramGraph graph) {
        String title = graph.getTitle() == null || graph.getTitle().isBlank()
                ? "Page-1" : escape(graph.getTitle());
        StringBuilder xml = new StringBuilder(1024);
        xml.append("<mxfile host=\"app.diagrams.net\" agent=\"agent-workbench\" type=\"device\">")
                .append("<diagram id=\"d1\" name=\"").append(title).append("\">")
                .append("<mxGraphModel dx=\"1200\" dy=\"800\" grid=\"1\" gridSize=\"10\" guides=\"1\" ")
                .append("tooltips=\"1\" connect=\"1\" arrows=\"1\" fold=\"1\" page=\"1\" pageScale=\"1\" ")
                .append("pageWidth=\"1600\" pageHeight=\"1200\" math=\"0\" shadow=\"0\">")
                .append("<root><mxCell id=\"0\"/><mxCell id=\"1\" parent=\"0\"/>");

        for (DiagramNode node : graph.nodes()) {
            xml.append("<mxCell id=\"").append(cellId(node.getId()))
                    .append("\" value=\"").append(escape(node.getLabel()))
                    .append("\" style=\"").append(styleFor(node.getShape()))
                    .append("\" vertex=\"1\" parent=\"1\">")
                    .append("<mxGeometry x=\"").append(node.getX())
                    .append("\" y=\"").append(node.getY())
                    .append("\" width=\"").append(node.getWidth())
                    .append("\" height=\"").append(node.getHeight())
                    .append("\" as=\"geometry\"/></mxCell>");
        }

        for (DiagramEdge edge : graph.edges()) {
            xml.append("<mxCell id=\"").append(cellId(edge.getId()))
                    .append("\" value=\"").append(escape(edge.getLabel()))
                    .append("\" style=\"edgeStyle=orthogonalEdgeStyle;rounded=0;html=1;endArrow=block;endFill=1;")
                    .append("strokeColor=#6c8ebf;\" edge=\"1\" parent=\"1\" source=\"")
                    .append(cellId(edge.getSource())).append("\" target=\"")
                    .append(cellId(edge.getTarget())).append("\">")
                    .append("<mxGeometry relative=\"1\" as=\"geometry\"/></mxCell>");
        }

        xml.append("</root></mxGraphModel></diagram></mxfile>");
        return xml.toString();
    }

    public static String cellId(String id) {
        return "n_" + id.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    static String styleFor(String shape) {
        return switch (shape == null ? "rounded" : shape) {
            case "rect" -> "rounded=0;whiteSpace=wrap;html=1;fillColor=#dae8fc;strokeColor=#6c8ebf;";
            case "diamond" -> "rhombus;whiteSpace=wrap;html=1;fillColor=#fff2cc;strokeColor=#d6b656;";
            case "ellipse" -> "ellipse;whiteSpace=wrap;html=1;fillColor=#d5e8d4;strokeColor=#82b366;";
            case "cylinder" -> "shape=cylinder3;whiteSpace=wrap;html=1;boundedLbl=1;backgroundOutline=1;size=15;"
                    + "fillColor=#f8cecc;strokeColor=#b85450;";
            case "note" -> "shape=note;whiteSpace=wrap;html=1;backgroundOutline=1;darkOpacity=0.05;"
                    + "fillColor=#fff2cc;strokeColor=#d6b656;";
            default -> "rounded=1;whiteSpace=wrap;html=1;fillColor=#dae8fc;strokeColor=#6c8ebf;";
        };
    }

    static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;")
                .replace("\r\n", "&#10;")
                .replace("\n", "&#10;")
                .replace("\r", "&#10;");
    }
}
