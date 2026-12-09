package cn.szenith.ai.domain.platform.runtime;

/**
 * 单次 run 的硬预算。
 *
 * <p>由运行时装饰器在事件层面强制执行（见 {@code BudgetedRuntime}），
 * 超限立即终止并让 run 进入 FAILED（错误码 {@code BUDGET_EXCEEDED}）。</p>
 *
 * @param maxTokens    本 run 允许的最大 token 数；<= 0 表示不限制
 * @param maxDuration  本 run 允许的最长耗时（毫秒）；<= 0 表示不限制
 * @param maxEvents    本 run 允许的最大事件数；<= 0 表示不限制
 * @param maxToolCalls 本 run 允许的最大工具调用次数；<= 0 表示不限制
 */
public record RunBudget(int maxTokens, long maxDuration, int maxEvents, int maxToolCalls) {

    public static final RunBudget UNLIMITED = new RunBudget(0, 0, 0, 0);

    public RunBudget {
        if (maxTokens < 0 || maxDuration < 0 || maxEvents < 0 || maxToolCalls < 0) {
            throw new IllegalArgumentException("预算不能为负数");
        }
    }

    public boolean limited() {
        return maxTokens > 0 || maxDuration > 0 || maxEvents > 0 || maxToolCalls > 0;
    }
}
