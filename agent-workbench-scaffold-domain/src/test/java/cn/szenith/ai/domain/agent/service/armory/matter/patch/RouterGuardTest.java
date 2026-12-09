package cn.szenith.ai.domain.agent.service.armory.matter.patch;

import com.google.adk.models.LlmResponse;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.Part;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RouterGuardTest {

    private final RouterGuard guard = new RouterGuard("sequential_draw_process");

    @Test
    void drawPromiseIsForcedIntoTransfer() {
        LlmResponse response = text("好的，我来画一个登录流程图。");

        LlmResponse guarded = guard.call(null, response).blockingGet();

        FunctionCall call = firstFunctionCall(guarded);
        assertTrue(call != null, "口头承诺必须被替换成真正的工具调用");
        assertEquals("transfer_to_agent", call.name().orElse(null));
        assertEquals("sequential_draw_process", call.args().orElseThrow().get("agent_name"));
    }

    @Test
    void knowledgeQuestionIsLeftUntouched() {
        LlmResponse response = text("Spring Cloud 和 Dubbo 的主要区别在于通信协议与生态。");

        assertNull(guard.call(null, response).blockingGet(), "知识问答不能被误转成绘图");
    }

    @Test
    void conceptQuestionContainingDrawWordIsLeftUntouched() {
        assertFalse(RouterGuard.shouldForceTransfer("什么是流程图？它和状态图有什么区别？"));
    }

    @Test
    void partialChunkIsNeverJudged() {
        LlmResponse response = text("好的，我来画").toBuilder().partial(true).build();
        assertNull(guard.call(null, response).blockingGet(), "流式分片只是半句话，不能据此转交");
    }

    @Test
    void existingFunctionCallIsRespected() {
        Part transfer = Part.builder()
                .functionCall(FunctionCall.builder()
                        .name("transfer_to_agent")
                        .args(java.util.Map.of("agent_name", "sequential_draw_process"))
                        .build())
                .build();
        LlmResponse response = LlmResponse.builder()
                .content(Content.builder().role("model").parts(List.of(transfer)).build())
                .build();

        assertNull(guard.call(null, response).blockingGet(), "模型已经正确调用工具时不再干预");
    }

    @Test
    void blankResponseIsLeftUntouched() {
        assertFalse(RouterGuard.shouldForceTransfer("   "));
        assertFalse(RouterGuard.shouldForceTransfer(null));
    }

    private static LlmResponse text(String value) {
        return LlmResponse.builder()
                .content(Content.builder().role("model").parts(List.of(Part.fromText(value))).build())
                .build();
    }

    private static FunctionCall firstFunctionCall(LlmResponse response) {
        return response.content()
                .flatMap(Content::parts)
                .orElse(List.of())
                .stream()
                .map(Part::functionCall)
                .filter(java.util.Optional::isPresent)
                .map(java.util.Optional::get)
                .findFirst()
                .orElse(null);
    }
}
