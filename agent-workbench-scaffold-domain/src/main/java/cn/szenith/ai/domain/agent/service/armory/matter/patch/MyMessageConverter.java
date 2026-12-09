package cn.szenith.ai.domain.agent.service.armory.matter.patch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.adk.models.LlmRequest;
import com.google.adk.models.springai.MessageConverter;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi.ChatCompletionRequest.StreamOptions;
import org.springframework.ai.content.Media;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.util.MimeType;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Spring AI 补丁
 * @author xiaofuge bugstack.cn @小傅哥
 * 2026/1/9 08:17
 */
public class MyMessageConverter extends MessageConverter {

    public MyMessageConverter(ObjectMapper objectMapper) {
        super(objectMapper);
    }

    /**
     * 双参重载同样加护栏。
     *
     * <p>项目自身的 {@code MySpringAI} 只调单参版本，但 ADK 官方 {@code SpringAI} 会调这个重载。
     * 若将来有人直接用官方适配器，结构化输出请求会绕过单参护栏直接踩链接错误，这里一并拦住。</p>
     */
    @Override
    public Prompt toLlmPrompt(LlmRequest llmRequest, ChatOptions modelDefaultOptions) {
        assertNoStructuredOutput(llmRequest);
        return super.toLlmPrompt(llmRequest, modelDefaultOptions);
    }

    @Override
    public Prompt toLlmPrompt(LlmRequest llmRequest) {

        // 护栏：ADK 1.14 的 Spring AI 适配层是按 spring-ai 2.0.1 编译的，一旦请求带
        // responseSchema / responseJsonSchema，它会走 ConfigMapper.toSpringAiChatOptions 的
        // StructuredOutputChatOptions.builder() 分支；而本工程用的是 spring-ai 1.1.8，
        // 该类没有嵌套 Builder，运行期会抛 NoSuchMethodError（链接期错误，栈里看不出根因）。
        // 这里提前拦下并给出可读信息，避免将来有人配了结构化输出后排查半天。
        // 详见 docs/adr/ADR-012-triage-router.md 的「spring-ai 版本约束」一节。
        assertNoStructuredOutput(llmRequest);

        List<Media> mediaList = new ArrayList<>();
        for (Content content : llmRequest.contents()) {
            for (Part part : content.parts().orElse(List.of())) {
                if (part.inlineData().isPresent()) {
                    // Handle inline media data (images, audio, video, etc.)
                    com.google.genai.types.Blob blob = part.inlineData().get();
                    if (blob.mimeType().isPresent() && blob.data().isPresent()) {
                        try {
                            MimeType mimeType = MimeType.valueOf(blob.mimeType().get());
                            // Create Media object from inline data using ByteArrayResource
                            org.springframework.core.io.ByteArrayResource resource =
                                    new org.springframework.core.io.ByteArrayResource(blob.data().get());
                            mediaList.add(new Media(mimeType, resource));
                        } catch (Exception e) {
                            // Log warning but continue processing other parts
                            // In production, consider proper logging framework
                            System.err.println(
                                    "Warning: Failed to parse media mime type: " + blob.mimeType().get());
                        }
                    }
                } else if (part.fileData().isPresent()) {
                    // Handle file-based media (URI references)
                    com.google.genai.types.FileData fileData = part.fileData().get();
                    if (fileData.mimeType().isPresent() && fileData.fileUri().isPresent()) {
                        try {
                            MimeType mimeType = MimeType.valueOf(fileData.mimeType().get());
                            // Create Media object from file URI
                            URI uri = URI.create(fileData.fileUri().get());
                            mediaList.add(new Media(mimeType, uri));
                        } catch (Exception e) {
                            System.err.println(
                                    "Warning: Failed to parse media mime type: " + fileData.mimeType().get());
                        }
                    }
                }
            }
        }

        Prompt llmPrompt = super.toLlmPrompt(llmRequest);
        llmPrompt.getUserMessage().getMedia().addAll(mediaList);

        // 判断是否有自定义配置（通过 CustomConfigPlugin 传递的 headers 和 model）
        // hasCustomHeaders：检查是否有 X-Custom-Base-Url / X-Custom-Api-Key / X-Custom-Completions-Path
        // hasCustomModel：检查 X-Custom-Model-Selected header，这是 CustomConfigPlugin 在用户主动选择自定义模型时设置的标记
        //   不使用 llmRequest.model().isPresent() 判断，因为无法区分「ADK 内部设置的 model」和「用户自定义的 model」
        boolean hasCustomHeaders = llmRequest.config().isPresent() &&
                llmRequest.config().get().httpOptions().isPresent() &&
                llmRequest.config().get().httpOptions().get().headers().isPresent() &&
                (llmRequest.config().get().httpOptions().get().headers().get().containsKey("X-Custom-Base-Url") ||
                 llmRequest.config().get().httpOptions().get().headers().get().containsKey("X-Custom-Api-Key") ||
                 llmRequest.config().get().httpOptions().get().headers().get().containsKey("X-Custom-Completions-Path"));

        boolean hasCustomModel = llmRequest.config().isPresent() &&
                llmRequest.config().get().httpOptions().isPresent() &&
                llmRequest.config().get().httpOptions().get().headers().isPresent() &&
                "true".equalsIgnoreCase(llmRequest.config().get().httpOptions().get().headers().get().get("X-Custom-Model-Selected"));

        if (hasCustomModel || hasCustomHeaders) {
            ChatOptions options = llmPrompt.getOptions();
            OpenAiChatOptions openAiOptions;

            if (options instanceof OpenAiChatOptions) {
                // 已经是 OpenAiChatOptions，直接使用
                openAiOptions = (OpenAiChatOptions) options;
            } else if (options instanceof ToolCallingChatOptions) {
                // 从 ToolCallingChatOptions 转换为 OpenAiChatOptions，保留 tools
                OpenAiChatOptions.Builder builder = OpenAiChatOptions.builder();
                ToolCallingChatOptions toolCallingChatOptions = (ToolCallingChatOptions) options;

                // 复制 toolCallbacks 和 toolNames，避免 tools 丢失
                List<ToolCallback> toolCallbacks = toolCallingChatOptions.getToolCallbacks();
                if (toolCallbacks != null && !toolCallbacks.isEmpty()) {
                    builder.toolCallbacks(toolCallbacks);
                }
                java.util.Set<String> toolNames = toolCallingChatOptions.getToolNames();
                if (toolNames != null && !toolNames.isEmpty()) {
                    builder.toolNames(toolNames);
                }

                // 复制其他参数
                if (toolCallingChatOptions.getTemperature() != null) {
                    builder.temperature(toolCallingChatOptions.getTemperature());
                }
                if (toolCallingChatOptions.getMaxTokens() != null) {
                    builder.maxTokens(toolCallingChatOptions.getMaxTokens());
                }
                if (toolCallingChatOptions.getTopP() != null) {
                    builder.topP(toolCallingChatOptions.getTopP());
                }
                if (toolCallingChatOptions.getModel() != null) {
                    builder.model(toolCallingChatOptions.getModel());
                }

                // 关键：入口/分诊智能体依赖「关闭 Spring AI 内部工具执行」，
                // 让 transfer_to_agent 由 ADK 真正执行。重建 options 时若丢掉这个开关，
                // 一旦用户切到自定义模型，Spring AI 会抢走工具执行权，转移直接失败。
                if (toolCallingChatOptions.getInternalToolExecutionEnabled() != null) {
                    builder.internalToolExecutionEnabled(
                            toolCallingChatOptions.getInternalToolExecutionEnabled());
                }

                openAiOptions = builder.build();
            } else {
                openAiOptions = OpenAiChatOptions.builder().build();
            }

            // 流式请求必须显式开启 stream_options.include_usage，否则网关不回 usage，
            // 上下文占比只能靠估算。从原始 options 继承，避免重建时丢掉 ChatModelNode
            // 设置的 streamUsage(true)（自定义模型路径也要走这里）。
            if (options instanceof OpenAiChatOptions) {
                openAiOptions.setStreamOptions(((OpenAiChatOptions) options).getStreamOptions());
            } else if (openAiOptions.getStreamOptions() == null) {
                openAiOptions.setStreamOptions(StreamOptions.INCLUDE_USAGE);
            }

            // 处理自定义 HTTP Headers
            if (hasCustomHeaders) {
                Map<String, String> customHeaders = llmRequest.config().get().httpOptions().get().headers().get();
                Map<String, String> existingHeaders = openAiOptions.getHttpHeaders();
                if (existingHeaders == null) {
                    existingHeaders = new HashMap<>();
                } else {
                    existingHeaders = new HashMap<>(existingHeaders);
                }

                if (customHeaders.containsKey("X-Custom-Base-Url")) {
                    existingHeaders.put("X-Custom-Base-Url", customHeaders.get("X-Custom-Base-Url"));
                }
                if (customHeaders.containsKey("X-Custom-Api-Key")) {
                    existingHeaders.put("X-Custom-Api-Key", customHeaders.get("X-Custom-Api-Key"));
                }
                if (customHeaders.containsKey("X-Custom-Completions-Path")) {
                    existingHeaders.put("X-Custom-Completions-Path", customHeaders.get("X-Custom-Completions-Path"));
                }

                openAiOptions.setHttpHeaders(existingHeaders);
            }

            // 处理自定义模型：用户配置的模型优先级高于 ChatModelNode 中配置的默认模型
            if (hasCustomModel) {
                String customModel = llmRequest.model().get();
                openAiOptions.setModel(customModel);
            }

            // 返回一个新的 Prompt 以包含更新后的 options
            return new Prompt(llmPrompt.getInstructions(), openAiOptions);
        }

        return llmPrompt;
    }

    /**
     * 拦截 ADK 结构化输出请求。
     *
     * <p>本工程固定在 spring-ai 1.1.x：ADK 1.14 编译在 2.0.1 上，2.0.1 的
     * {@code StructuredOutputChatOptions} 才有 {@code builder()} 与嵌套 {@code Builder}，
     * 1.1.x 没有。触发条件是 {@code GenerateContentConfig.responseSchema()} 或
     * {@code responseJsonSchema()} 非空。当前 DrawIO 链路不使用结构化输出，这里显式失败
     * 比运行期 {@code NoSuchMethodError} 更可诊断。</p>
     *
     * @throws UnsupportedOperationException 请求携带结构化输出 schema 时
     */
    private static void assertNoStructuredOutput(LlmRequest llmRequest) {
        boolean hasSchema = llmRequest.config()
                .map(config -> config.responseSchema().isPresent()
                        || config.responseJsonSchema().isPresent())
                .orElse(false);
        if (hasSchema) {
            throw new UnsupportedOperationException(
                    "当前工程使用 spring-ai 1.1.x，ADK 1.14 的结构化输出路径"
                            + "（responseSchema / responseJsonSchema）需要 spring-ai 2.0.1+，"
                            + "否则运行期会抛 NoSuchMethodError: StructuredOutputChatOptions.builder()。"
                            + "请移除该 agent 的结构化输出配置，或整体升级到 Spring Boot 4 / "
                            + "Spring Framework 7 / Jackson 3 后再启用。");
        }
    }

}
