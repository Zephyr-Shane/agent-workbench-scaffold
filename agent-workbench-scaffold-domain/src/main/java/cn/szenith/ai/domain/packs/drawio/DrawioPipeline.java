package cn.szenith.ai.domain.packs.drawio;

import cn.szenith.ai.domain.packs.drawio.layout.DiagramLayout;
import cn.szenith.ai.domain.packs.drawio.model.DiagramGraph;
import cn.szenith.ai.domain.packs.drawio.parser.DiagramStreamParser;
import cn.szenith.ai.domain.packs.drawio.render.DrawioXmlWriter;
import cn.szenith.ai.domain.packs.drawio.validator.DiagramValidator;

/**
 * 语义图 → 校验 → 布局 → Draw.io XML 的唯一入口。
 */
public class DrawioPipeline {

    private final DiagramStreamParser parser = new DiagramStreamParser();
    private final DiagramValidator validator = new DiagramValidator();
    private final DiagramLayout layout = new DiagramLayout();
    private final DrawioXmlWriter writer = new DrawioXmlWriter();

    public Result build(String rawModelOutput) {
        DiagramGraph graph = parser.parse(rawModelOutput);
        validator.validate(graph);
        layout.apply(graph);
        return new Result(graph, writer.write(graph));
    }

    public DiagramGraph parse(String rawModelOutput) {
        return parser.parse(rawModelOutput);
    }

    public static final class Result {
        private final DiagramGraph graph;
        private final String xml;

        public Result(DiagramGraph graph, String xml) {
            this.graph = graph;
            this.xml = xml;
        }

        public DiagramGraph graph() {
            return graph;
        }

        public String xml() {
            return xml;
        }
    }
}
