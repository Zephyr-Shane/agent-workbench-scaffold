package cn.szenith.ai.domain.agent.service.armory.matter.patch;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 容错的工具执行管理器。
 *
 * <p>部分 OpenAI 兼容网关在流式返回 tool_call 时，function.name 可能为空。
 * Spring AI 的 {@link DefaultToolCallingManager} 会直接对 name 调 {@code equals()}
 * 抛 NPE，把整条对话流打断（前端表现为「卡死、无任何后续」）。</p>
 *
 * <p>这里在执行前把 name 为空的畸形 tool_call 剔除，只把合法调用交给默认实现，
 * 既保留了正常的 MCP 工具执行，又不会因为一条脏数据让整轮失败。</p>
 */
public class SafeToolCallingManager implements ToolCallingManager {

    private final ToolCallingManager delegate;

    public SafeToolCallingManager() {
        this(DefaultToolCallingManager.builder().build());
    }

    public SafeToolCallingManager(ToolCallingManager delegate) {
        this.delegate = delegate;
    }

    @Override
    public List<ToolDefinition> resolveToolDefinitions(ToolCallingChatOptions chatOptions) {
        return delegate.resolveToolDefinitions(chatOptions);
    }

    @Override
    public ToolExecutionResult executeToolCalls(Prompt prompt, ChatResponse chatResponse) {
        return delegate.executeToolCalls(prompt, sanitize(chatResponse));
    }

    /** 把整条响应里的畸形 tool_call 清洗掉，再交给默认管理器。 */
    public static ChatResponse sanitize(ChatResponse response) {
        if (response == null || response.getResults() == null || response.getResults().isEmpty()) {
            return response;
        }
        return ChatResponse.builder()
                .from(response)
                .generations(sanitizeGenerations(response.getResults()))
                .build();
    }

    /**
     * 去掉 name 为空的 tool_call，并丢弃因此变空的 generation。
     * 核心逻辑不依赖 {@link ChatResponse}，便于单测。
     */
    public static List<Generation> sanitizeGenerations(List<Generation> generations) {
        if (generations == null || generations.isEmpty()) {
            return generations;
        }
        List<Generation> sanitized = new ArrayList<>(generations.size());
        for (Generation generation : generations) {
            AssistantMessage cleaned = sanitizeToolCalls(generation.getOutput());
            sanitized.add(cleaned == generation.getOutput()
                    ? generation
                    : new Generation(cleaned, generation.getMetadata()));
        }
        return sanitized;
    }

    /** 剔除 name 为空的 tool_call；若全部畸形，则退化成纯文本消息。 */
    public static AssistantMessage sanitizeToolCalls(AssistantMessage message) {
        if (message == null || !message.hasToolCalls()) {
            return message;
        }
        List<AssistantMessage.ToolCall> valid = message.getToolCalls().stream()
                .filter(call -> call != null && StringUtils.hasText(call.name()))
                .toList();
        if (valid.size() == message.getToolCalls().size()) {
            return message;
        }
        return AssistantMessage.builder()
                .content(message.getText())
                .properties(message.getMetadata())
                .toolCalls(valid)
                .media(message.getMedia())
                .build();
    }

    /** 消息里是否存在至少一个合法的 tool_call（name 非空）。 */
    public static boolean hasValidToolCall(AssistantMessage message) {
        return message != null
                && message.getToolCalls() != null
                && message.getToolCalls().stream()
                .anyMatch(call -> call != null && StringUtils.hasText(call.name()));
    }

    /** 响应里是否存在至少一个合法的 tool_call（name 非空）。 */
    public static boolean hasValidToolCall(ChatResponse response) {
        if (response == null || response.getResults() == null) {
            return false;
        }
        return response.getResults().stream()
                .map(Generation::getOutput)
                .anyMatch(SafeToolCallingManager::hasValidToolCall);
    }
}
