package cn.szenith.ai.domain.agent.service.armory.matter.patch;

import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.model.tool.DefaultToolExecutionEligibilityPredicate;
import org.springframework.ai.model.tool.ToolExecutionEligibilityPredicate;

/**
 * 只在存在「合法」tool_call 时才触发 Spring AI 内部工具执行。
 *
 * <p>默认判定器只看「有没有 tool_call」，兼容网关返回 name 为空的脏调用时，
 * 仍会进入 {@code DefaultToolCallingManager} 并抛 NPE。这里额外要求至少一个
 * tool_call 的 name 非空，从源头避免畸形调用进入执行阶段。</p>
 */
public class SafeToolExecutionEligibilityPredicate implements ToolExecutionEligibilityPredicate {

    private final ToolExecutionEligibilityPredicate delegate = new DefaultToolExecutionEligibilityPredicate();

    @Override
    public boolean test(ChatOptions promptOptions, ChatResponse chatResponse) {
        if (!delegate.test(promptOptions, chatResponse)) {
            return false;
        }
        // 有工具调用，但必须至少有一个 name 合法，否则按「纯文本响应」处理
        return SafeToolCallingManager.hasValidToolCall(chatResponse);
    }
}
