package cn.szenith.ai.domain.packs.drawio.parser;

import cn.szenith.ai.domain.packs.drawio.model.DiagramGraph;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析模型输出的逐行 JSON，累积为语义图。
 *
 * <p>同时兼容 P3 之前的 {@code drawio_node/drawio_edge} 协议：只取 id/label/source/target，
 * 丢弃模型给的 XML 与坐标，由服务端重新布局与生成 XML。</p>
 */
public class DiagramStreamParser {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern VALUE_ATTR = Pattern.compile("value=(['\"])(.*?)\\1", Pattern.DOTALL);

    public DiagramGraph parse(String raw) {
        DiagramGraph graph = new DiagramGraph();
        if (raw == null || raw.isBlank()) {
            return graph;
        }
        for (String line : raw.split("\\R")) {
            parseLine(line, graph);
        }
        return graph;
    }

    private void parseLine(String rawLine, DiagramGraph graph) {
        String line = rawLine == null ? "" : rawLine.trim();
        if (line.isEmpty() || line.startsWith("```") || line.startsWith("//")) {
            return;
        }
        JsonNode node = readJson(line);
        if (node == null || !node.isObject()) {
            return;
        }
        String type = text(node, "type");
        if (type == null) {
            return;
        }
        switch (type) {
            case "node", "drawio_node" -> {
                String id = text(node, "id");
                String label = text(node, "label");
                if (label == null) {
                    label = text(node, "value");
                }
                if (label == null) {
                    label = extractXmlValue(text(node, "xml"));
                }
                String shape = text(node, "shape");
                if (shape == null) {
                    shape = inferShape(text(node, "xml"));
                }
                graph.putNode(id, label, shape);
            }
            case "edge", "drawio_edge" -> {
                String source = firstNonNull(text(node, "from"), text(node, "source"));
                String target = firstNonNull(text(node, "to"), text(node, "target"));
                graph.putEdge(text(node, "id"), source, target, text(node, "label"));
            }
            default -> {
                // done / drawio_done 只携带标题；user / diagram 等不进入语义图
                if ("done".equals(type) || "drawio_done".equals(type)) {
                    graph.putTitle(text(node, "title"));
                }
            }
        }
    }

    private JsonNode readJson(String line) {
        try {
            return JSON.readTree(line);
        } catch (Exception ignored) {
            int start = line.indexOf('{');
            int end = line.lastIndexOf('}');
            if (start >= 0 && end > start) {
                try {
                    return JSON.readTree(line.substring(start, end + 1));
                } catch (Exception ignoredAgain) {
                    return null;
                }
            }
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return text == null || text.isBlank() ? null : text;
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

    private static String extractXmlValue(String xml) {
        if (xml == null) {
            return null;
        }
        Matcher matcher = VALUE_ATTR.matcher(xml);
        if (!matcher.find()) {
            return null;
        }
        return unescapeXml(matcher.group(2));
    }

    private static String inferShape(String xml) {
        if (xml == null) {
            return null;
        }
        String lower = xml.toLowerCase();
        if (lower.contains("rhombus")) {
            return "diamond";
        }
        if (lower.contains("ellipse")) {
            return "ellipse";
        }
        if (lower.contains("shape=cylinder")) {
            return "cylinder";
        }
        if (lower.contains("shape=note")) {
            return "note";
        }
        if (lower.contains("rounded=0")) {
            return "rect";
        }
        return null;
    }

    private static String unescapeXml(String value) {
        return value.replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&");
    }
}
