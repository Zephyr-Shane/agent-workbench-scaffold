package cn.szenith.ai.domain.agent.service.armory.matter.patch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 覆盖「兼容网关返回 name 为空的流式 tool_call」导致的 NPE 场景。
 *
 * <p>只测纯清洗逻辑，避免依赖 ChatResponse 的日志初始化（测试 classpath 里
 * wrench jar 带了旧版 spring-boot logback 类，会干扰 logback 启动）。</p>
 */
class SafeToolCallingManagerTest {

    private static AssistantMessage.ToolCall call(String name, String args) {
        return new AssistantMessage.ToolCall("call-1", "function", name, args);
    }

    @Test
    @DisplayName("剔除 name 为空的 tool_call，其余保留")
    void sanitizeDropsBlankNameToolCall() {
        AssistantMessage message = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(call(null, "{}"), call("baidu-search", "{\"q\":\"x\"}")))
                .build();

        AssistantMessage cleaned = SafeToolCallingManager.sanitizeToolCalls(message);

        assertEquals(1, cleaned.getToolCalls().size());
        assertEquals("baidu-search", cleaned.getToolCalls().get(0).name());
    }

    @Test
    @DisplayName("全部畸形时退化成纯文本，不再带 tool_call")
    void sanitizeAllInvalidBecomesPlainText() {
        AssistantMessage message = AssistantMessage.builder()
                .content("好的，我来画")
                .toolCalls(List.of(call(null, "{}"), call("   ", "{}")))
                .build();

        AssistantMessage cleaned = SafeToolCallingManager.sanitizeToolCalls(message);

        assertFalse(cleaned.hasToolCalls());
        assertEquals("好的，我来画", cleaned.getText());
    }

    @Test
    @DisplayName("合法 tool_call 原样返回同一个对象")
    void sanitizeKeepsValidToolCall() {
        AssistantMessage message = AssistantMessage.builder()
                .toolCalls(List.of(call("baidu-search", "{}")))
                .build();

        assertSame(message, SafeToolCallingManager.sanitizeToolCalls(message));
    }

    @Test
    @DisplayName("hasValidToolCall 只认 name 非空的调用")
    void hasValidToolCallRequiresName() {
        assertTrue(SafeToolCallingManager.hasValidToolCall(AssistantMessage.builder()
                .toolCalls(List.of(call("baidu-search", "{}")))
                .build()));
        assertFalse(SafeToolCallingManager.hasValidToolCall(AssistantMessage.builder()
                .toolCalls(List.of(call(null, "{}")))
                .build()));
        assertFalse(SafeToolCallingManager.hasValidToolCall(AssistantMessage.builder()
                .content("hello")
                .build()));
        assertFalse(SafeToolCallingManager.hasValidToolCall((AssistantMessage) null));
    }

    @Test
    @DisplayName("批量清洗：畸形 generation 退化、合法 generation 保留")
    void sanitizeGenerationsMixed() {
        AssistantMessage invalid = AssistantMessage.builder()
                .content("纯文本")
                .toolCalls(List.of(call(null, "{}")))
                .build();
        AssistantMessage valid = AssistantMessage.builder()
                .toolCalls(List.of(call("baidu-search", "{}")))
                .build();

        var generations = SafeToolCallingManager.sanitizeGenerations(List.of(
                new org.springframework.ai.chat.model.Generation(invalid),
                new org.springframework.ai.chat.model.Generation(valid)));

        assertEquals(2, generations.size());
        assertFalse(generations.get(0).getOutput().hasToolCalls());
        assertEquals("纯文本", generations.get(0).getOutput().getText());
        assertEquals(1, generations.get(1).getOutput().getToolCalls().size());
    }
}
