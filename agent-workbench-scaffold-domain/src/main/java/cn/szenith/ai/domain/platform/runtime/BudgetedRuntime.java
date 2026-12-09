package cn.szenith.ai.domain.platform.runtime;

import cn.szenith.ai.domain.platform.model.KernelStatus;
import io.reactivex.rxjava3.core.Flowable;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 预算装饰器：包裹任意 {@link AgentRuntime}，在事件层面强制执行 {@link RunBudget}。
 *
 * <p>超限时向上游发出 {@link RunBudgetExceededException} 并取消上游订阅，
 * {@code RunService} 会把 run 置为 FAILED 并记录 {@code BUDGET_EXCEEDED}。
 * 预算来自服务端配置，客户端无法覆盖。</p>
 *
 * <p>实现用 {@code concatMap} 而不是 {@code Flowable.create}：前者在超限时
 * 会真正取消上游，且已放行的事件不会被错误吞掉（同步源也一样）。</p>
 */
public class BudgetedRuntime implements AgentRuntime {

    private final AgentRuntime delegate;

    public BudgetedRuntime(AgentRuntime delegate) {
        this.delegate = delegate;
    }

    @Override
    public String name() {
        return delegate.name();
    }

    @Override
    public Flowable<RuntimeEvent> run(RuntimeRequest request) {
        RunBudget budget = request.getBudget() == null ? RunBudget.UNLIMITED : request.getBudget();
        if (!budget.limited()) {
            return delegate.run(request);
        }
        long startedAt = System.currentTimeMillis();
        AtomicInteger events = new AtomicInteger();
        AtomicInteger toolCalls = new AtomicInteger();
        AtomicLong tokens = new AtomicLong();

        Flowable<RuntimeEvent> checked = delegate.run(request).concatMap(event -> {
            String exceeded = check(budget, startedAt, events, toolCalls, tokens, event);
            if (exceeded != null) {
                return Flowable.error(new RunBudgetExceededException(exceeded));
            }
            return Flowable.just(event);
        });

        if (budget.maxDuration() > 0) {
            // 事件级检查挡不住「上游卡住不发射」，用 timeout 兜底
            checked = checked
                    .timeout(budget.maxDuration(), TimeUnit.MILLISECONDS)
                    .onErrorResumeNext(error -> error instanceof TimeoutException
                            ? Flowable.error(new RunBudgetExceededException("maxDuration=" + budget.maxDuration()))
                            : Flowable.error(error));
        }
        return checked;
    }

    /**
     * @return 超限原因；未超限返回 null
     */
    private String check(RunBudget budget,
                         long startedAt,
                         AtomicInteger events,
                         AtomicInteger toolCalls,
                         AtomicLong tokens,
                         RuntimeEvent event) {
        if (budget.maxDuration() > 0 && System.currentTimeMillis() - startedAt > budget.maxDuration()) {
            return "maxDuration=" + budget.maxDuration();
        }
        if (budget.maxEvents() > 0 && events.incrementAndGet() > budget.maxEvents()) {
            return "maxEvents=" + budget.maxEvents();
        }
        if (KernelStatus.EVENT_TOOL_CALL.equals(event.getType())
                && budget.maxToolCalls() > 0
                && toolCalls.incrementAndGet() > budget.maxToolCalls()) {
            return "maxToolCalls=" + budget.maxToolCalls();
        }
        if (KernelStatus.EVENT_USAGE.equals(event.getType()) && event.getPayload() != null) {
            Object total = event.getPayload().get("totalTokens");
            if (total instanceof Number number && budget.maxTokens() > 0
                    && tokens.addAndGet(number.longValue()) > budget.maxTokens()) {
                return "maxTokens=" + budget.maxTokens();
            }
        }
        return null;
    }

    @Override
    public void cancel(String runId) {
        delegate.cancel(runId);
    }
}
