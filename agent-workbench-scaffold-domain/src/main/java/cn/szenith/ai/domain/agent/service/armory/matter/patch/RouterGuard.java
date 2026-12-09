package cn.szenith.ai.domain.agent.service.armory.matter.patch;

import com.google.adk.agents.CallbackContext;
import com.google.adk.agents.Callbacks;
import com.google.adk.models.LlmResponse;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.Part;
import io.reactivex.rxjava3.core.Maybe;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 分诊路由的确定性兜底。
 *
 * <p>背景：入口智能体把「问答」和「绘图」分开——问答自己回答，绘图必须调用
 * {@code transfer_to_agent} 交给绘图流水线。模型偶尔会「口头答应」却不调工具，
 * 例如直接回一句「好的，我来画一个登录流程图」。这一轮既没有正文回答、也没有图表，
 * 用户看到的就是「许愿式回复」。</p>
 *
 * <p>这里在模型返回后做一次非常保守的判定：<b>只有当模型自己明确说了「我来画 / 开始绘制 /
 * 已为你生成…」这类绘图承诺，却没有任何工具调用时</b>，才把这段文本替换成一次
 * {@code transfer_to_agent} 调用，强制进入绘图流水线。真正的知识问答（解释概念、
 * 判断意图）不会命中这些短语，因此不会被误转。</p>
 */
public final class RouterGuard implements Callbacks.AfterModelCallback {

    /** 模型「承诺要画图」的典型说法。命中即说明它选了绘图分支，只是忘了调工具。 */
    private static final List<String> DRAW_PROMISES = List.of(
            "我来画", "我帮你画", "帮你画", "为你画",
            "我来绘制", "我为你绘制", "下面画", "接下来画", "现在画",
            "开始绘制", "马上绘制", "将为你绘制",
            "我来生成", "我为你生成", "已为你生成",
            "图表已生成", "画好了", "绘制完成", "正在绘制");

    private final String targetAgent;

    public RouterGuard(String targetAgent) {
        this.targetAgent = targetAgent;
    }

    @Override
    public Maybe<LlmResponse> call(CallbackContext callbackContext, LlmResponse response) {
        if (response == null) {
            return Maybe.empty();
        }
        // 流式分片不判定：分片只是一句话的一部分，最终聚合事件才代表完整输出。
        if (response.partial().orElse(false)) {
            return Maybe.empty();
        }
        // 已经调用了工具（包括正常的 transfer_to_agent）就尊重模型的选择。
        if (hasFunctionCall(response)) {
            return Maybe.empty();
        }
        if (!shouldForceTransfer(extractText(response))) {
            return Maybe.empty();
        }
        return Maybe.just(forceTransfer(response));
    }

    /** 纯函数，便于单测与离线评测：模型文本是否构成「绘图承诺」。 */
    public static boolean shouldForceTransfer(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String normalized = text.replaceAll("\\s+", "");
        for (String marker : DRAW_PROMISES) {
            if (normalized.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    /** 把「口头承诺」替换成一次真正的 transfer_to_agent 调用。 */
    private LlmResponse forceTransfer(LlmResponse response) {
        // 补一个稳定 id：部分网关/前端会按 id 关联函数调用与响应，
        // 空 id 虽然 ADK 能处理，但会让事件流里的调用难以追踪。
        FunctionCall call = FunctionCall.builder()
                .name("transfer_to_agent")
                .args(Map.of("agent_name", targetAgent))
                .id("router-guard-" + java.util.UUID.randomUUID())
                .build();
        Content content = Content.builder()
                .role("model")
                .parts(List.of(Part.builder().functionCall(call).build()))
                .build();
        return response.toBuilder()
                .content(content)
                .partial(false)
                .build();
    }

    private static boolean hasFunctionCall(LlmResponse response) {
        return response.content()
                .flatMap(Content::parts)
                .map(parts -> parts.stream().anyMatch(part -> part.functionCall().isPresent()))
                .orElse(false);
    }

    private static String extractText(LlmResponse response) {
        Optional<Content> content = response.content();
        if (content.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        content.get().parts().orElse(List.of()).forEach(part -> {
            // 思考内容不算「承诺」，避免把内部推理当成要执行的指令
            boolean thought = part.thought().orElse(false);
            if (!thought && part.text().isPresent()) {
                text.append(part.text().get());
            }
        });
        return text.toString();
    }
}
