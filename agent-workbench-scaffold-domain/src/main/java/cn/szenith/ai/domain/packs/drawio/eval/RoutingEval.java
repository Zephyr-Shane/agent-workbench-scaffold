package cn.szenith.ai.domain.packs.drawio.eval;

import cn.szenith.ai.domain.agent.service.armory.matter.patch.RouterGuard;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 入口分诊（router）的离线评测。
 *
 * <p>与 {@link EvalRunner} 一样，这里评测的是「平台侧判定逻辑」，输入是**已经录制下来的
 * 路由输出**：要么是一次 {@code transfer_to_agent} 调用，要么是一段纯文本。评测目标有两个：</p>
 * <ol>
 *   <li>真正想画图的输出（显式工具调用，或「我来画…」这类口头承诺）必须被判为 {@code DRAW}；</li>
 *   <li>知识问答的纯文本不能被 {@link RouterGuard} 误判成绘图。</li>
 * </ol>
 *
 * <p>模型本身「该不该画」的准确率需要在 live 模式下重新录制输出后再评；这里守住的是
 * 平台不会因为解析/兜底逻辑把路由判错。</p>
 */
public final class RoutingEval {

    public static final String DEFAULT_RESOURCE = "packs/drawio/eval/routing-cases.json";

    private static final ObjectMapper JSON = new ObjectMapper();

    private RoutingEval() {
    }

    public enum Route {
        ANSWER,
        DRAW
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Case {
        private String id;
        private String prompt;
        /** 录制的 router 输出：transfer_to_agent 调用 JSON，或纯文本。 */
        private String routerOutput;
        /** 期望路由：answer / draw */
        private String expectedRoute;
    }

    @Data
    public static class Result {
        private final List<Case> cases;
        private final List<String> failures;

        Result(List<Case> cases, List<String> failures) {
            this.cases = cases;
            this.failures = failures;
        }

        public int total() {
            return cases.size();
        }

        public int passed() {
            return cases.size() - failures.size();
        }

        /** 路由正确率（0~1） */
        public double accuracy() {
            return cases.isEmpty() ? 0d : passed() / (double) cases.size();
        }

        public List<String> failures() {
            return failures;
        }

        public String report() {
            StringBuilder sb = new StringBuilder();
            sb.append("Routing eval: ").append(passed()).append('/').append(total())
                    .append(" passed, accuracy=")
                    .append(String.format("%.2f%%", accuracy() * 100)).append('\n');
            for (String failure : failures) {
                sb.append("  - ").append(failure).append('\n');
            }
            return sb.toString();
        }
    }

    public static List<Case> load() {
        return load(DEFAULT_RESOURCE);
    }

    public static List<Case> load(String resource) {
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("找不到路由评测集: " + resource);
            }
            return JSON.readValue(in, new TypeReference<List<Case>>() {
            });
        } catch (IOException e) {
            throw new IllegalStateException("读取路由评测集失败: " + resource, e);
        }
    }

    /**
     * 平台侧对一段路由输出的最终判定。
     *
     * <p>显式 {@code transfer_to_agent} 调用一定进入绘图；纯文本里出现绘图承诺时，
     * {@link RouterGuard} 会在运行时把它改写成工具调用，因此这里同样判为绘图。</p>
     */
    public static Route classify(String routerOutput) {
        if (routerOutput == null || routerOutput.isBlank()) {
            return Route.ANSWER;
        }
        if (routerOutput.contains("transfer_to_agent")) {
            return Route.DRAW;
        }
        return RouterGuard.shouldForceTransfer(routerOutput) ? Route.DRAW : Route.ANSWER;
    }

    public static Result run(List<Case> cases) {
        List<String> failures = new ArrayList<>();
        for (Case item : cases) {
            Route actual = classify(item.getRouterOutput());
            Route expected = "draw".equalsIgnoreCase(item.getExpectedRoute()) ? Route.DRAW : Route.ANSWER;
            if (actual != expected) {
                failures.add(item.getId() + ": 期望 " + expected + "，实际 " + actual
                        + "（prompt=" + item.getPrompt() + "）");
            }
        }
        return new Result(cases, failures);
    }
}
