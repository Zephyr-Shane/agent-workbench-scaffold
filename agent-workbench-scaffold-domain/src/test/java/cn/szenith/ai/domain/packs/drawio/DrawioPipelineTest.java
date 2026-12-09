package cn.szenith.ai.domain.packs.drawio;

import cn.szenith.ai.domain.packs.drawio.layout.DiagramLayout;
import cn.szenith.ai.domain.packs.drawio.model.DiagramGraph;
import cn.szenith.ai.domain.packs.drawio.render.DrawioXmlWriter;
import cn.szenith.ai.domain.packs.drawio.validator.DiagramValidationException;
import cn.szenith.ai.domain.packs.drawio.validator.DiagramValidator;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DrawioPipelineTest {

    private final DrawioPipeline pipeline = new DrawioPipeline();

    @Test
    void semanticGraphProducesStableXmlAndDedupes() {
        String raw = String.join("\n",
                "{\"type\":\"node\",\"id\":\"2\",\"label\":\"用户\",\"shape\":\"ellipse\"}",
                "{\"type\":\"node\",\"id\":\"3\",\"label\":\"登录\",\"shape\":\"diamond\"}",
                "{\"type\":\"node\",\"id\":\"4\",\"label\":\"首页\"}",
                "{\"type\":\"edge\",\"id\":\"e1\",\"from\":\"2\",\"to\":\"3\",\"label\":\"提交\"}",
                "{\"type\":\"edge\",\"from\":\"3\",\"to\":\"4\",\"label\":\"成功\"}",
                "{\"type\":\"edge\",\"from\":\"3\",\"to\":\"4\",\"label\":\"成功\"}",
                "{\"type\":\"done\"}");

        DrawioPipeline.Result first = pipeline.build(raw);
        DrawioPipeline.Result second = pipeline.build(raw);

        assertEquals(3, first.graph().nodeCount());
        assertEquals(2, first.graph().edgeCount(), "重复连线应被去重");
        assertEquals(first.xml(), second.xml(), "同输入必须得到同输出");

        String xml = first.xml();
        assertTrue(xml.startsWith("<mxfile"));
        assertTrue(xml.contains("id=\"n_2\""));
        assertTrue(xml.contains("id=\"n_3\""));
        assertTrue(xml.contains("rhombus;"));
        assertTrue(xml.contains("ellipse;"));
        assertTrue(xml.contains("source=\"n_2\" target=\"n_3\""));
        assertFalse(xml.contains("source=\"n_3\" target=\"n_4\" label"));
    }

    @Test
    void legacyNodeXmlIsReducedToSemanticsAndRelayouted() {
        String raw = String.join("\n",
                "{\"type\":\"drawio_node\",\"id\":\"2\",\"label\":\"判断\",\"xml\":\"<mxCell id='2' value='判断' style='rhombus;' vertex='1' parent='1'><mxGeometry x='999' y='999' width='10' height='10' as='geometry'/></mxCell>\"}",
                "{\"type\":\"drawio_node\",\"id\":\"3\",\"xml\":\"<mxCell id='3' value='结束' vertex='1' parent='1'><mxGeometry x='888' y='888' width='10' height='10' as='geometry'/></mxCell>\"}",
                "{\"type\":\"drawio_edge\",\"id\":\"e1\",\"source\":\"2\",\"target\":\"3\"}");

        DrawioPipeline.Result result = pipeline.build(raw);
        String xml = result.xml();

        assertEquals("判断", result.graph().node("2").getLabel());
        assertEquals("结束", result.graph().node("3").getLabel());
        assertEquals("diamond", result.graph().node("2").getShape());
        assertFalse(xml.contains("x=\"999\""), "模型给的坐标必须被丢弃");
        assertFalse(xml.contains("width=\"10\""), "模型给的尺寸必须被丢弃");
        assertTrue(xml.contains("id=\"n_2\""));
    }

    @Test
    void danglingEdgeIsRejected() {
        String raw = String.join("\n",
                "{\"type\":\"node\",\"id\":\"2\",\"label\":\"A\"}",
                "{\"type\":\"edge\",\"from\":\"2\",\"to\":\"9\"}");

        DiagramValidationException error = assertThrows(DiagramValidationException.class,
                () -> pipeline.build(raw));
        assertEquals("DANGLING_EDGE", error.getCode());
    }

    @Test
    void emptyGraphIsRejected() {
        DiagramValidationException error = assertThrows(DiagramValidationException.class,
                () -> pipeline.build("这里没有 JSON"));
        assertEquals("EMPTY_GRAPH", error.getCode());
    }

    @Test
    void labelsAreEscaped() {
        String raw = "{\"type\":\"node\",\"id\":\"2\",\"label\":\"<script>alert('x')</script>\"}";
        String xml = pipeline.build(raw).xml();
        assertFalse(xml.contains("<script>"));
        assertTrue(xml.contains("&lt;script&gt;"));
        assertTrue(xml.contains("&apos;x&apos;"));
    }

    @Test
    void layoutHasNoOverlapAndHandlesCycle() {
        DiagramGraph graph = pipeline.parse(String.join("\n",
                "{\"type\":\"node\",\"id\":\"2\",\"label\":\"A\"}",
                "{\"type\":\"node\",\"id\":\"3\",\"label\":\"B\"}",
                "{\"type\":\"edge\",\"from\":\"2\",\"to\":\"3\"}",
                "{\"type\":\"edge\",\"from\":\"3\",\"to\":\"2\"}"));
        new DiagramValidator().validate(graph);
        new DiagramLayout().apply(graph);

        Set<String> positions = new HashSet<>();
        graph.nodes().forEach(node -> positions.add(node.getX() + "," + node.getY()));
        assertEquals(graph.nodeCount(), positions.size(), "节点坐标不能重叠");
        assertTrue(graph.nodes().stream().allMatch(node -> node.getX() >= 80 && node.getY() >= 80));
    }

    @Test
    void writerIsSelectableByShape() {
        String xml = pipeline.build(String.join("\n",
                "{\"type\":\"node\",\"id\":\"2\",\"label\":\"DB\",\"shape\":\"database\"}",
                "{\"type\":\"node\",\"id\":\"3\",\"label\":\"说明\",\"shape\":\"note\"}")).xml();
        assertTrue(xml.contains("shape=cylinder3"));
        assertTrue(xml.contains("shape=note"));
    }

    @Test
    void xmlWriterExposesStableCellId() {
        assertEquals("n_2", DrawioXmlWriter.cellId("2"));
        assertEquals("n_a_b", DrawioXmlWriter.cellId("a b"));
    }

    /**
     * Gate 3：服务端生成的 XML 必须在多样例上保持良构。
     * 样例覆盖不同规模、形状与特殊字符，解析失败即说明转义或标签闭合有问题。
     */
    @Test
    void twentyGeneratedSamplesProduceWellFormedXml() throws Exception {
        String[] shapes = {"rect", "ellipse", "diamond", "rounded", "database", "note"};
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();

        for (int i = 1; i <= 20; i++) {
            int nodeCount = 2 + (i % 6);
            List<String> lines = new ArrayList<>();
            for (int n = 1; n <= nodeCount; n++) {
                lines.add(String.format(
                        "{\"type\":\"node\",\"id\":\"n%d\",\"label\":\"节点 %d & <x>\",\"shape\":\"%s\"}",
                        n, n, shapes[(i + n) % shapes.length]));
            }
            for (int n = 1; n < nodeCount; n++) {
                lines.add(String.format(
                        "{\"type\":\"edge\",\"id\":\"e%d\",\"from\":\"n%d\",\"to\":\"n%d\",\"label\":\"边 %d\"}",
                        n, n, n + 1, n));
            }
            lines.add("{\"type\":\"done\"}");

            String xml = pipeline.build(String.join("\n", lines)).xml();
            factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            assertTrue(xml.startsWith("<mxfile"), "样例 " + i + " 必须是标准 mxfile");
        }
    }
}
