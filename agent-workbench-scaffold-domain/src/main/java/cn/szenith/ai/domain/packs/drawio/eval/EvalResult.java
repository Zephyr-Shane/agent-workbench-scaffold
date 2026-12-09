package cn.szenith.ai.domain.packs.drawio.eval;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 评测汇总指标 + 文本报告。可直接打印到 CI 日志。
 */
@Data
public class EvalResult {

    private final List<EvalCaseResult> cases;

    private EvalResult(List<EvalCaseResult> cases) {
        this.cases = cases;
    }

    public static EvalResult of(List<EvalCaseResult> cases) {
        return new EvalResult(cases);
    }

    public int total() {
        return cases.size();
    }

    public int passed() {
        return (int) cases.stream().filter(EvalCaseResult::isOk).count();
    }

    /** XML 合法率（结构校验通过的比例） */
    public double validRate() {
        return total() == 0 ? 0d : passed() / (double) total();
    }

    /** 平均节点重叠率 */
    public double averageOverlapRatio() {
        return cases.stream().mapToDouble(EvalCaseResult::getOverlapRatio).average().orElse(0d);
    }

    public long p95ElapsedMs() {
        if (cases.isEmpty()) {
            return 0L;
        }
        List<Long> sorted = cases.stream().map(EvalCaseResult::getElapsedMs).sorted().toList();
        int index = (int) Math.ceil(sorted.size() * 0.95) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    public Map<String, Integer> passedByCategory() {
        Map<String, Integer> counts = new TreeMap<>();
        for (EvalCaseResult item : cases) {
            counts.merge(item.getCategory() == null ? "unknown" : item.getCategory(), item.isOk() ? 1 : 0, Integer::sum);
        }
        return counts;
    }

    public Map<String, Integer> totalByCategory() {
        Map<String, Integer> counts = new TreeMap<>();
        for (EvalCaseResult item : cases) {
            counts.merge(item.getCategory() == null ? "unknown" : item.getCategory(), 1, Integer::sum);
        }
        return counts;
    }

    /**
     * 失败用例及原因，供 CI 快速定位。
     */
    public Map<String, List<String>> failures() {
        Map<String, List<String>> failed = new LinkedHashMap<>();
        for (EvalCaseResult item : cases) {
            if (!item.isOk()) {
                failed.put(item.getId(), item.getFailures());
            }
        }
        return failed;
    }

    public String report() {
        StringBuilder sb = new StringBuilder();
        sb.append("DrawIO eval: ").append(passed()).append('/').append(total())
                .append(" passed, validRate=").append(formatPercent(validRate()))
                .append(", avgOverlap=").append(formatPercent(averageOverlapRatio()))
                .append(", p95=").append(p95ElapsedMs()).append("ms\n");
        Map<String, Integer> passedByCategory = passedByCategory();
        Map<String, Integer> totalByCategory = totalByCategory();
        for (Map.Entry<String, Integer> entry : totalByCategory.entrySet()) {
            sb.append("  - ").append(entry.getKey()).append(": ")
                    .append(passedByCategory.getOrDefault(entry.getKey(), 0))
                    .append('/').append(entry.getValue()).append('\n');
        }
        Map<String, List<String>> failures = failures();
        if (!failures.isEmpty()) {
            sb.append("失败用例：\n");
            failures.forEach((id, reasons) -> sb.append("  - ").append(id).append(": ")
                    .append(String.join("；", reasons)).append('\n'));
        }
        return sb.toString();
    }

    private static String formatPercent(double value) {
        return String.format("%.2f%%", value * 100);
    }
}
