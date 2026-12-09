package cn.szenith.ai.domain.packs.drawio.runtime;

import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.runtime.RuntimeEvent;
import cn.szenith.ai.domain.platform.runtime.RuntimeRequest;
import io.reactivex.rxjava3.subscribers.TestSubscriber;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScriptedSemanticRuntimeTest {

    /**
     * 演示运行时必须在独立线程上按节奏发射：首帧不能等到整个脚本跑完才出现，
     * 否则 SSE 只能一次性收到全部事件，无法验证断线续传。
     */
    @Test
    void firstEventArrivesBeforeScriptCompletes() {
        ScriptedSemanticRuntime runtime = new ScriptedSemanticRuntime(300L);
        RuntimeRequest request = RuntimeRequest.builder()
                .workspaceId("ws_test")
                .conversationId("c1")
                .turnId("t1")
                .runId("r1")
                .agentId("300000")
                .input("demo")
                .build();

        long begin = System.currentTimeMillis();
        TestSubscriber<RuntimeEvent> subscriber = runtime.run(request).test();
        subscriber.awaitCount(1);
        long elapsed = System.currentTimeMillis() - begin;

        assertTrue(elapsed < 1000, "首帧应立即可见，而不是等待 9 行脚本执行完");
        assertEquals(1, subscriber.values().size());
        assertEquals(KernelStatus.EVENT_RUN_STARTED, subscriber.values().get(0).getType());
        subscriber.cancel();
    }
}
