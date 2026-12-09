package cn.szenith.ai.domain.packs.drawio.eval;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvalRunnerTest {

    private final List<EvalCase> cases = new EvalCaseLoader().load();
    private final EvalRunner runner = new EvalRunner();

    @Test
    void loadsAtLeastTwentyCasesAcrossFourCategories() {
        assertTrue(cases.size() >= 20, "评测集至少 20 条，实际 " + cases.size());
        assertEquals(java.util.Set.of("flowchart", "uml", "sequence", "architecture"),
                cases.stream().map(EvalCase::getCategory).collect(java.util.stream.Collectors.toSet()));
        assertTrue(cases.stream().map(EvalCase::getId).distinct().count() == cases.size(), "用例 id 不能重复");
    }

    @Test
    void allCasesPassBaseline() {
        EvalResult result = runner.run(cases);
        assertTrue(result.validRate() >= 0.99,
                "XML 合法率应达到 99%：\n" + result.report());
        assertTrue(result.averageOverlapRatio() <= 0.05,
                "节点重叠率应 ≤ 5%：\n" + result.report());
        assertTrue(result.p95ElapsedMs() < 500,
                "单条管线耗时 P95 应远低于 500ms：\n" + result.report());
    }

    @Test
    void reportContainsCategoryBreakdown() {
        String report = runner.run(cases).report();
        assertTrue(report.contains("flowchart"));
        assertTrue(report.contains("uml"));
        assertTrue(report.contains("sequence"));
        assertTrue(report.contains("architecture"));
        assertTrue(report.contains("validRate="));
    }

    @Test
    void invalidOutputIsReportedAsValidationFailure() {
        EvalCase broken = EvalCase.builder()
                .id("broken")
                .category("flowchart")
                .modelOutput("{\"type\":\"node\",\"id\":\"2\",\"label\":\"开始\"}\n"
                        + "{\"type\":\"edge\",\"id\":\"e1\",\"from\":\"2\",\"to\":\"99\"}\n")
                .build();
        EvalResult result = runner.run(List.of(broken));
        assertEquals(0, result.passed());
        assertTrue(result.failures().get("broken").get(0).contains("DANGLING_EDGE"));
    }
}
