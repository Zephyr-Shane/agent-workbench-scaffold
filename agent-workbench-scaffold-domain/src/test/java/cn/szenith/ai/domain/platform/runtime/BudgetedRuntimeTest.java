package cn.szenith.ai.domain.platform.runtime;

import cn.szenith.ai.domain.platform.model.KernelStatus;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.subscribers.TestSubscriber;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BudgetedRuntimeTest {

    @Test
    void passesEventsThroughWhenWithinBudget() {
        TestSubscriber<RuntimeEvent> subscriber = new BudgetedRuntime(new CountingRuntime(5))
                .run(request(new RunBudget(0, 60_000, 10, 10)))
                .test();

        subscriber.assertComplete();
        assertEquals(5, subscriber.values().size());
    }

    @Test
    void unlimitedBudgetDoesNotWrap() {
        CountingRuntime delegate = new CountingRuntime(3);
        TestSubscriber<RuntimeEvent> subscriber = new BudgetedRuntime(delegate)
                .run(request(RunBudget.UNLIMITED))
                .test();

        subscriber.assertComplete();
        assertEquals(3, subscriber.values().size());
    }

    @Test
    void exceedingMaxEventsFailsWithBudgetExceeded() {
        TestSubscriber<RuntimeEvent> subscriber = new BudgetedRuntime(new CountingRuntime(50))
                .run(request(new RunBudget(0, 60_000, 5, 0)))
                .test();

        subscriber.assertError(error -> error instanceof RunBudgetExceededException e
                && "maxEvents=5".equals(e.getReason()));
        assertEquals(5, subscriber.values().size(), "只放行预算内的事件");
    }

    @Test
    void exceedingMaxToolCallsFails() {
        AgentRuntime toolRuntime = new DelegatingRuntime(request -> Flowable.range(1, 5)
                .map(i -> RuntimeEvent.builder()
                        .type(KernelStatus.EVENT_TOOL_CALL)
                        .payload(Map.of("name", "tool" + i))
                        .build()));

        TestSubscriber<RuntimeEvent> subscriber = new BudgetedRuntime(toolRuntime)
                .run(request(new RunBudget(0, 60_000, 0, 2)))
                .test();

        subscriber.assertError(RunBudgetExceededException.class);
        assertEquals(2, subscriber.values().size());
    }

    @Test
    void exceedingMaxTokensFails() {
        AgentRuntime usageRuntime = new DelegatingRuntime(request -> Flowable.just(
                RuntimeEvent.builder().type(KernelStatus.EVENT_USAGE)
                        .payload(Map.of("totalTokens", 60)).build(),
                RuntimeEvent.builder().type(KernelStatus.EVENT_USAGE)
                        .payload(Map.of("totalTokens", 60)).build()));

        TestSubscriber<RuntimeEvent> subscriber = new BudgetedRuntime(usageRuntime)
                .run(request(new RunBudget(100, 60_000, 0, 0)))
                .test();

        subscriber.assertError(error -> error instanceof RunBudgetExceededException e
                && "maxTokens=100".equals(e.getReason()));
        assertEquals(1, subscriber.values().size(), "第二个 usage 超限，不应放行");
    }

    @Test
    void exceedingMaxDurationFails() throws InterruptedException {
        AgentRuntime slowRuntime = new DelegatingRuntime(request -> Flowable.interval(20, TimeUnit.MILLISECONDS)
                .map(i -> RuntimeEvent.builder().type(KernelStatus.EVENT_TEXT_DELTA)
                        .payload(Map.of("content", "tick")).build()));

        TestSubscriber<RuntimeEvent> subscriber = new BudgetedRuntime(slowRuntime)
                .run(request(new RunBudget(0, 100, 0, 0)))
                .test();

        assertTrue(subscriber.await(5, TimeUnit.SECONDS), "应在超时后终止");
        subscriber.assertError(RunBudgetExceededException.class);
    }

    @Test
    void synchronousSourceStopsForwardingAfterExceedingBudget() {
        CountingRuntime delegate = new CountingRuntime(100);
        TestSubscriber<RuntimeEvent> subscriber = new BudgetedRuntime(delegate)
                .run(request(new RunBudget(0, 60_000, 3, 0)))
                .test();

        subscriber.assertError(RunBudgetExceededException.class);
        assertEquals(3, subscriber.values().size(), "超限后不再向下游转发");
    }

    private RuntimeRequest request(RunBudget budget) {
        return RuntimeRequest.builder()
                .workspaceId("ws_test")
                .conversationId("c1")
                .turnId("t1")
                .runId("r1")
                .agentId("300000")
                .input("test")
                .budget(budget)
                .build();
    }

    /**
     * 固定发 n 个文本事件的同步运行时。
     */
    private static final class CountingRuntime implements AgentRuntime {

        private final int count;
        final AtomicInteger emitted = new AtomicInteger();

        CountingRuntime(int count) {
            this.count = count;
        }

        @Override
        public String name() {
            return "counting";
        }

        @Override
        public Flowable<RuntimeEvent> run(RuntimeRequest request) {
            return Flowable.range(1, count).map(i -> {
                emitted.incrementAndGet();
                return RuntimeEvent.builder()
                        .type(KernelStatus.EVENT_TEXT_DELTA)
                        .payload(Map.of("content", "e" + i))
                        .build();
            });
        }

        @Override
        public void cancel(String runId) {
            // no-op
        }
    }

    /**
     * 用 lambda 提供事件源的最小 AgentRuntime 实现。
     */
    private static final class DelegatingRuntime implements AgentRuntime {

        private final java.util.function.Function<RuntimeRequest, Flowable<RuntimeEvent>> source;

        DelegatingRuntime(java.util.function.Function<RuntimeRequest, Flowable<RuntimeEvent>> source) {
            this.source = source;
        }

        @Override
        public String name() {
            return "delegating";
        }

        @Override
        public Flowable<RuntimeEvent> run(RuntimeRequest request) {
            return source.apply(request);
        }

        @Override
        public void cancel(String runId) {
            // no-op
        }
    }
}
