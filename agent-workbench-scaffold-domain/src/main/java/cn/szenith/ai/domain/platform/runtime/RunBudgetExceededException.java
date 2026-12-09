package cn.szenith.ai.domain.platform.runtime;

/**
 * 预算超限异常。由 {@code BudgetedRuntime} 抛出，最终让 run 进入 FAILED。
 */
public class RunBudgetExceededException extends RuntimeException {

    private final String reason;

    public RunBudgetExceededException(String reason) {
        super("run 预算超限: " + reason);
        this.reason = reason;
    }

    public String getReason() {
        return reason;
    }
}
