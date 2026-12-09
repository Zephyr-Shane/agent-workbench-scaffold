package cn.szenith.ai.domain.platform.runtime;

import io.reactivex.rxjava3.core.Flowable;

/**
 * Agent 运行时 SPI。
 *
 * <p>平台只依赖本接口；ADK、LangChain4j 或其它引擎都通过 Adapter 实现，
 * 避免内核被具体框架绑死。对应 ADR-002。</p>
 */
public interface AgentRuntime {

    /** 运行时唯一标识，例如 fake / adk */
    String name();

    /**
     * 执行一次请求，按顺序产出事件。实现必须保证不并发写乱序。
     */
    Flowable<RuntimeEvent> run(RuntimeRequest request);

    /**
     * 取消某个 run 的上游执行。默认空实现；有长连接/模型的实现应真正中止请求。
     */
    default void cancel(String runId) {
        // 无状态运行时无需处理
    }
}
