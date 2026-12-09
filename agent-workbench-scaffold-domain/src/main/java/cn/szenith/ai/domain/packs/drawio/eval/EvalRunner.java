package cn.szenith.ai.domain.packs.drawio.eval;

import cn.szenith.ai.domain.packs.drawio.DrawioPipeline;
import cn.szenith.ai.domain.packs.drawio.model.DiagramEdge;
import cn.szenith.ai.domain.packs.drawio.model.DiagramGraph;
import cn.szenith.ai.domain.packs.drawio.model.DiagramNode;
import cn.szenith.ai.domain.packs.drawio.validator.DiagramValidationException;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 逐条跑评测用例，产出可聚合的指标。
 *
 * <p>「节点重叠率」用轴对齐矩形相交面积近似：同一层（同 x）相邻节点纵向间距固定，
 * 只要布局行距小于节点高度就会重叠，因此这个指标能真实反映布局是否拥挤。</p>
 */
public class EvalRunner {

    private final DrawioPipeline pipeline;

    public EvalRunner() {
        this(new DrawioPipeline());
    }

    public EvalRunner(DrawioPipeline pipeline) {
        this.pipeline = pipeline;
    }

    public EvalResult run(List<EvalCase> cases) {
        List<EvalCaseResult> results = new ArrayList<>();
        for (EvalCase evalCase : cases) {
            results.add(runOne(evalCase));
        }
        return EvalResult.of(results);
    }

    public EvalCaseResult runOne(EvalCase evalCase) {
        long startedAt = System.nanoTime();
        try {
            DrawioPipeline.Result result = pipeline.build(evalCase.getModelOutput());
            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;
            DiagramGraph graph = result.graph();
            List<String> failures = new ArrayList<>();
            if (evalCase.getMinNodes() != null && graph.nodeCount() < evalCase.getMinNodes()) {
                failures.add("节点数 " + graph.nodeCount() + " < " + evalCase.getMinNodes());
            }
            if (evalCase.getMinEdges() != null && graph.edgeCount() < evalCase.getMinEdges()) {
                failures.add("连线数 " + graph.edgeCount() + " < " + evalCase.getMinEdges());
            }
            if (evalCase.getRequiredLabels() != null) {
                List<String> labels = graph.nodes().stream().map(DiagramNode::getLabel).toList();
                for (String required : evalCase.getRequiredLabels()) {
                    if (labels.stream().noneMatch(label -> label != null && label.contains(required))) {
                        failures.add("缺少标签：" + required);
                    }
                }
            }
            boolean xmlValid = result.xml() != null
                    && result.xml().startsWith("<mxfile")
                    && result.xml().contains("<mxCell");
            if (!xmlValid) {
                failures.add("XML 结构不合法");
            }
            double overlap = overlapRatio(graph);
            return EvalCaseResult.builder()
                    .id(evalCase.getId())
                    .category(evalCase.getCategory())
                    .ok(failures.isEmpty())
                    .failures(failures)
                    .nodeCount(graph.nodeCount())
                    .edgeCount(graph.edgeCount())
                    .overlapRatio(overlap)
                    .elapsedMs(elapsedMs)
                    .xmlSize(result.xml() == null ? 0 : result.xml().length())
                    .build();
        } catch (DiagramValidationException validation) {
            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;
            return EvalCaseResult.builder()
                    .id(evalCase.getId())
                    .category(evalCase.getCategory())
                    .ok(false)
                    .failures(List.of("校验失败 " + validation.getCode() + "：" + validation.getMessage()))
                    .elapsedMs(elapsedMs)
                    .build();
        }
    }

    /**
     * 重叠率 = 有重叠的节点对 / 所有节点对。布局正确时应为 0。
     */
    static double overlapRatio(DiagramGraph graph) {
        List<DiagramNode> nodes = new ArrayList<>(graph.nodes());
        if (nodes.size() < 2) {
            return 0d;
        }
        int pairs = 0;
        int overlapped = 0;
        for (int i = 0; i < nodes.size(); i++) {
            for (int j = i + 1; j < nodes.size(); j++) {
                pairs++;
                if (intersects(nodes.get(i), nodes.get(j))) {
                    overlapped++;
                }
            }
        }
        return pairs == 0 ? 0d : overlapped / (double) pairs;
    }

    private static boolean intersects(DiagramNode a, DiagramNode b) {
        if (Objects.equals(a.getId(), b.getId())) {
            return false;
        }
        return a.getX() < b.getX() + b.getWidth()
                && b.getX() < a.getX() + a.getWidth()
                && a.getY() < b.getY() + b.getHeight()
                && b.getY() < a.getY() + a.getHeight();
    }
}
