package cn.szenith.ai.domain.agent.service.armory.matter.patch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.adk.models.BaseLlm;
import com.google.adk.models.BaseLlmConnection;
import com.google.adk.models.LlmRequest;
import com.google.adk.models.LlmResponse;
import com.google.adk.models.springai.MessageConverter;
import com.google.adk.models.springai.error.SpringAIErrorMapper;
import com.google.adk.models.springai.observability.SpringAIObservabilityHandler;
import com.google.adk.models.springai.properties.SpringAIProperties;
import io.reactivex.rxjava3.core.BackpressureStrategy;
import io.reactivex.rxjava3.core.Flowable;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.StreamingChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.Objects;

/**
 * Spring AI 补丁
 * @author xiaofuge bugstack.cn @小傅哥
 * 2026/1/9 08:20
 */
public class MySpringAI extends BaseLlm {

    private final ChatModel chatModel;
    private final StreamingChatModel streamingChatModel;
    private final ObjectMapper objectMapper;
    private final MessageConverter messageConverter;
    private final SpringAIObservabilityHandler observabilityHandler;

    public MySpringAI(ChatModel chatModel) {
        super(extractModelName(chatModel));
        this.chatModel = Objects.requireNonNull(chatModel, "chatModel cannot be null");
        this.streamingChatModel =
                (chatModel instanceof StreamingChatModel) ? (StreamingChatModel) chatModel : null;
        this.objectMapper = new ObjectMapper();
        this.messageConverter = new MyMessageConverter(objectMapper);
        this.observabilityHandler =
                new SpringAIObservabilityHandler(createDefaultObservabilityConfig());
    }

    public MySpringAI(ChatModel chatModel, String modelName) {
        super(Objects.requireNonNull(modelName, "model name cannot be null"));
        this.chatModel = Objects.requireNonNull(chatModel, "chatModel cannot be null");
        this.streamingChatModel =
                (chatModel instanceof StreamingChatModel) ? (StreamingChatModel) chatModel : null;
        this.objectMapper = new ObjectMapper();
        this.messageConverter = new MyMessageConverter(objectMapper);
        this.observabilityHandler =
                new SpringAIObservabilityHandler(createDefaultObservabilityConfig());
    }

    public MySpringAI(StreamingChatModel streamingChatModel) {
        super(extractModelName(streamingChatModel));
        this.chatModel =
                (streamingChatModel instanceof ChatModel) ? (ChatModel) streamingChatModel : null;
        this.streamingChatModel =
                Objects.requireNonNull(streamingChatModel, "streamingChatModel cannot be null");
        this.objectMapper = new ObjectMapper();
        this.messageConverter = new MyMessageConverter(objectMapper);
        this.observabilityHandler =
                new SpringAIObservabilityHandler(createDefaultObservabilityConfig());
    }

    public MySpringAI(StreamingChatModel streamingChatModel, String modelName) {
        super(Objects.requireNonNull(modelName, "model name cannot be null"));
        this.chatModel =
                (streamingChatModel instanceof ChatModel) ? (ChatModel) streamingChatModel : null;
        this.streamingChatModel =
                Objects.requireNonNull(streamingChatModel, "streamingChatModel cannot be null");
        this.objectMapper = new ObjectMapper();
        this.messageConverter = new MyMessageConverter(objectMapper);
        this.observabilityHandler =
                new SpringAIObservabilityHandler(createDefaultObservabilityConfig());
    }

    public MySpringAI(ChatModel chatModel, StreamingChatModel streamingChatModel, String modelName) {
        super(Objects.requireNonNull(modelName, "model name cannot be null"));
        this.chatModel = Objects.requireNonNull(chatModel, "chatModel cannot be null");
        this.streamingChatModel =
                Objects.requireNonNull(streamingChatModel, "streamingChatModel cannot be null");
        this.objectMapper = new ObjectMapper();
        this.messageConverter = new MyMessageConverter(objectMapper);
        this.observabilityHandler =
                new SpringAIObservabilityHandler(createDefaultObservabilityConfig());
    }

    public MySpringAI(
            ChatModel chatModel,
            StreamingChatModel streamingChatModel,
            String modelName,
            SpringAIProperties.Observability observabilityConfig) {
        super(Objects.requireNonNull(modelName, "model name cannot be null"));
        this.chatModel = Objects.requireNonNull(chatModel, "chatModel cannot be null");
        this.streamingChatModel =
                Objects.requireNonNull(streamingChatModel, "streamingChatModel cannot be null");
        this.objectMapper = new ObjectMapper();
        this.messageConverter = new MyMessageConverter(objectMapper);
        this.observabilityHandler =
                new SpringAIObservabilityHandler(
                        Objects.requireNonNull(observabilityConfig, "observabilityConfig cannot be null"));
    }

    public MySpringAI(
            ChatModel chatModel, String modelName, SpringAIProperties.Observability observabilityConfig) {
        super(Objects.requireNonNull(modelName, "model name cannot be null"));
        this.chatModel = Objects.requireNonNull(chatModel, "chatModel cannot be null");
        this.streamingChatModel =
                (chatModel instanceof StreamingChatModel) ? (StreamingChatModel) chatModel : null;
        this.objectMapper = new ObjectMapper();
        this.messageConverter = new MyMessageConverter(objectMapper);
        this.observabilityHandler =
                new SpringAIObservabilityHandler(
                        Objects.requireNonNull(observabilityConfig, "observabilityConfig cannot be null"));
    }

    public MySpringAI(
            StreamingChatModel streamingChatModel,
            String modelName,
            SpringAIProperties.Observability observabilityConfig) {
        super(Objects.requireNonNull(modelName, "model name cannot be null"));
        this.chatModel =
                (streamingChatModel instanceof ChatModel) ? (ChatModel) streamingChatModel : null;
        this.streamingChatModel =
                Objects.requireNonNull(streamingChatModel, "streamingChatModel cannot be null");
        this.objectMapper = new ObjectMapper();
        this.messageConverter = new MyMessageConverter(objectMapper);
        this.observabilityHandler =
                new SpringAIObservabilityHandler(
                        Objects.requireNonNull(observabilityConfig, "observabilityConfig cannot be null"));
    }

    @Override
    public Flowable<LlmResponse> generateContent(LlmRequest llmRequest, boolean stream) {
        if (stream) {
            if (this.streamingChatModel == null) {
                return Flowable.error(new IllegalStateException("StreamingChatModel is not configured"));
            }

            return generateStreamingContent(llmRequest);
        } else {
            if (this.chatModel == null) {
                return Flowable.error(new IllegalStateException("ChatModel is not configured"));
            }

            return generateContent(llmRequest);
        }
    }

    private Flowable<LlmResponse> generateContent(LlmRequest llmRequest) {
        SpringAIObservabilityHandler.RequestContext context =
                observabilityHandler.startRequest(model(), "chat");

        try {
            Prompt prompt = messageConverter.toLlmPrompt(llmRequest);
            observabilityHandler.logRequest(prompt.toString(), model());

            ChatResponse chatResponse = chatModel.call(prompt);
            LlmResponse llmResponse = withFunctionCallIds(messageConverter.toLlmResponse(chatResponse));

            observabilityHandler.logResponse(extractTextFromResponse(llmResponse), model());

            // Extract token counts if available
            int totalTokens = extractTokenCount(chatResponse);
            int inputTokens = extractInputTokenCount(chatResponse);
            int outputTokens = extractOutputTokenCount(chatResponse);

            observabilityHandler.recordSuccess(context, totalTokens, inputTokens, outputTokens);
            return Flowable.just(llmResponse);
        } catch (Exception e) {
            observabilityHandler.recordError(context, e);
            SpringAIErrorMapper.MappedError mappedError = SpringAIErrorMapper.mapError(e);

            return Flowable.error(new RuntimeException(mappedError.getNormalizedMessage(), e));
        }
    }

    /**
     * 流式调用模型，并补发一个「聚合后的完整最终事件」。
     *
     * <p>这是 ADK 的硬性约定：{@code partial=true} 的事件只推给调用方、<b>不会落库</b>，
     * 也不会写入 {@code outputKey}；只有非 partial 的最终事件才会写进 session 与 state。
     * 之前这里只把每个分片原样发出去、从不聚合，导致：</p>
     * <ul>
     *   <li>模型明明产出了文字（usageMetadata.candidatesTokenCount &gt; 0），
     *       但 session 里存下来的 assistant 消息 {@code content.parts} 全是空的；</li>
     *   <li>下一轮模型读不到上一轮说了什么 / 画了什么 → 表现成「失忆」；</li>
     *   <li>{@code analysis_result} 一直是空的 → drawer 的兜底「输入为空就直接开画」
     *       被触发，于是「继续任务」又画了一张新图。</li>
     * </ul>
     *
     * <p>实现对齐官方 {@code com.google.adk.models.springai.SpringAI} 的 StreamAggregation：
     * 分片统一标记 {@code partial=true, turnComplete=null}，最后再发一个
     * {@code partial=false, turnComplete=true} 的聚合事件（携带完整文本、usage 与 finishReason）。</p>
     */
    private Flowable<LlmResponse> generateStreamingContent(LlmRequest llmRequest) {
        SpringAIObservabilityHandler.RequestContext context =
                observabilityHandler.startRequest(model(), "streaming");

        return Flowable.defer(
                () -> {
                    try {
                        Prompt prompt = messageConverter.toLlmPrompt(llmRequest);
                        observabilityHandler.logRequest(prompt.toString(), model());

                        StreamAggregation aggregation = new StreamAggregation();
                        return Flowable.fromPublisher(streamingChatModel.stream(prompt))
                                .concatMap(
                                        chatResponse ->
                                                aggregation.accept(
                                                        withFunctionCallIds(
                                                                messageConverter.toLlmResponse(
                                                                        chatResponse, true))))
                                .concatWith(Flowable.defer(aggregation::aggregatedResponse))
                                .doOnComplete(
                                        () -> observabilityHandler.recordSuccess(context, 0, 0, 0))
                                .onErrorResumeNext(
                                        error -> {
                                            observabilityHandler.recordError(context, error);
                                            SpringAIErrorMapper.MappedError mappedError =
                                                    SpringAIErrorMapper.mapError(error);
                                            return Flowable.error(
                                                    new RuntimeException(
                                                            mappedError.getNormalizedMessage(), error));
                                        });
                    } catch (Exception e) {
                        observabilityHandler.recordError(context, e);
                        SpringAIErrorMapper.MappedError mappedError = SpringAIErrorMapper.mapError(e);
                        return Flowable.error(
                                new RuntimeException(mappedError.getNormalizedMessage(), e));
                    }
                });
    }

    /**
     * 单次流的状态：把分片里的文本按顺序拼起来，最后产出一个完整的聚合响应。
     *
     * <p>相邻的普通文本（或相邻的思考文本）合并成一个 part；函数调用、图片等其它 part
     * 原样按到达顺序保留，保证工具调用不被文本合并破坏。</p>
     *
     * <p>逻辑独立于 Spring AI，便于单测覆盖（{@code ChatResponse} 在测试环境会因
     * logback 类路径污染而初始化失败）。</p>
     */
    static final class StreamAggregation {
        private final java.util.List<com.google.genai.types.Part> parts = new java.util.ArrayList<>();
        private final StringBuilder text = new StringBuilder();
        private boolean textIsThought;
        private com.google.genai.types.GenerateContentResponseUsageMetadata usage;
        private String modelVersion;
        private LlmResponse finishingChunk;
        private boolean receivedChunk;

        /** 吸收一个已经转换成 ADK 的分片，返回要实时推给调用方的 partial 事件。 */
        Flowable<LlmResponse> accept(LlmResponse chunk) {
            receivedChunk = true;
            chunk.usageMetadata().ifPresent(chunkUsage -> usage = chunkUsage);
            chunk.modelVersion().ifPresent(version -> modelVersion = version);
            if (chunk.finishReason().isPresent()) {
                finishingChunk = chunk;
            }

            java.util.List<com.google.genai.types.Part> chunkParts =
                    chunk.content().flatMap(com.google.genai.types.Content::parts)
                            .orElse(java.util.List.of());
            if (chunkParts.isEmpty()) {
                // 没有内容的分片（例如只带 finish_reason / usage）不向前端推送
                return Flowable.empty();
            }

            for (com.google.genai.types.Part part : chunkParts) {
                if (part.text().isPresent()) {
                    boolean isThought = part.thought().orElse(false);
                    if (isThought != textIsThought) {
                        flushText();
                    }
                    textIsThought = isThought;
                    text.append(part.text().get());
                } else {
                    flushText();
                    parts.add(part);
                }
            }

            // 分片一律标记为 partial：ADK 不会落库，但会实时推给调用方用于打字机效果
            return Flowable.just(
                    chunk.toBuilder()
                            .partial(true)
                            .turnComplete(null)
                            .errorCode(null)
                            .errorMessage(null)
                            .build());
        }

        private void flushText() {
            if (text.isEmpty()) {
                return;
            }
            com.google.genai.types.Part.Builder part =
                    com.google.genai.types.Part.builder().text(text.toString());
            if (textIsThought) {
                part.thought(true);
            }
            parts.add(part.build());
            text.setLength(0);
        }

        /** 收尾：产出唯一一个可落库、可写 outputKey 的最终事件。 */
        Flowable<LlmResponse> aggregatedResponse() {
            if (!receivedChunk) {
                return Flowable.empty();
            }
            flushText();
            LlmResponse.Builder aggregated =
                    LlmResponse.builder().partial(false).turnComplete(true).modelVersion(modelVersion);
            // 即使流里没有内容也要收尾，和 Gemini 行为一致
            if (!parts.isEmpty()) {
                aggregated.content(
                        com.google.genai.types.Content.builder()
                                .role("model")
                                .parts(parts)
                                .build());
            }
            if (usage != null) {
                aggregated.usageMetadata(usage);
            }
            if (finishingChunk != null) {
                aggregated
                        .finishReason(finishingChunk.finishReason().orElse(null))
                        .errorCode(finishingChunk.errorCode().orElse(null))
                        .errorMessage(finishingChunk.errorMessage().orElse(null));
            }
            return Flowable.just(aggregated.build());
        }
    }

    /**
     * 清洗函数调用：丢掉网关返回的 name 为空的畸形 tool_call，并给没有 id 的调用补一个
     * 客户端 id，保证 partial 分片与最终聚合事件里的调用能对上。
     *
     * <p>name 为空的调用会让 ADK 在工具分发时直接失败（而 Spring AI 内部执行时只会抛
     * NPE）。这里统一在进入 ADK 之前剔除，宁可这一轮少一次工具调用，也不能打断整轮对话。</p>
     */
    private static LlmResponse withFunctionCallIds(LlmResponse response) {
        if (response.content().isEmpty()) {
            return response;
        }
        com.google.genai.types.Content content = response.content().get();
        java.util.List<com.google.genai.types.Part> parts =
                content.parts().orElse(java.util.List.of());
        boolean hasBlankName =
                parts.stream().anyMatch(MySpringAI::hasBlankFunctionCallName);
        boolean needsId =
                parts.stream()
                        .anyMatch(
                                part ->
                                        part.functionCall()
                                                .filter(MySpringAI::lacksId)
                                                .isPresent());
        if (!hasBlankName && !needsId) {
            return response;
        }
        return response.toBuilder()
                .content(
                        content.toBuilder()
                                .parts(
                                        parts.stream()
                                                .filter(part -> !hasBlankFunctionCallName(part))
                                                .map(MySpringAI::withFunctionCallId)
                                                .collect(java.util.stream.Collectors.toList()))
                                .build())
                .build();
    }

    private static boolean hasBlankFunctionCallName(com.google.genai.types.Part part) {
        return part.functionCall()
                .map(call -> call.name().map(String::isBlank).orElse(true))
                .orElse(false);
    }

    private static com.google.genai.types.Part withFunctionCallId(
            com.google.genai.types.Part part) {
        return part.functionCall()
                .filter(MySpringAI::lacksId)
                .map(
                        call ->
                                part.toBuilder()
                                        .functionCall(
                                                call.toBuilder()
                                                        .id(
                                                                com.google.adk.models.FunctionCallIds
                                                                        .generateClientFunctionCallId())
                                                        .build())
                                        .build())
                .orElse(part);
    }

    private static boolean lacksId(com.google.genai.types.FunctionCall call) {
        return call.id().map(String::isEmpty).orElse(true);
    }

    @Override
    public BaseLlmConnection connect(LlmRequest llmRequest) {
        throw new UnsupportedOperationException(
                "Live connection is not supported for Spring AI models.");
    }

    private static String extractModelName(Object model) {
        // Spring AI models may not always have a straightforward way to get model name
        // This is a fallback that can be overridden by providing explicit model name
        String className = model.getClass().getSimpleName();
        return className.toLowerCase().replace("chatmodel", "").replace("model", "");
    }

    private SpringAIProperties.Observability createDefaultObservabilityConfig() {
        SpringAIProperties.Observability config = new SpringAIProperties.Observability();
        config.setEnabled(true);
        config.setMetricsEnabled(true);
        config.setIncludeContent(false);
        return config;
    }

    private int extractTokenCount(ChatResponse chatResponse) {
        // Spring AI may include usage metadata in the response
        // This is a simplified implementation - actual token counts depend on provider
        try {
            if (chatResponse.getMetadata() != null && chatResponse.getMetadata().getUsage() != null) {
                return chatResponse.getMetadata().getUsage().getTotalTokens();
            }
        } catch (Exception e) {
            // Ignore errors in token extraction
        }
        return 0;
    }

    private int extractInputTokenCount(ChatResponse chatResponse) {
        try {
            if (chatResponse.getMetadata() != null && chatResponse.getMetadata().getUsage() != null) {
                return chatResponse.getMetadata().getUsage().getPromptTokens();
            }
        } catch (Exception e) {
            // Ignore errors in token extraction
        }
        return 0;
    }

    private int extractOutputTokenCount(ChatResponse chatResponse) {
        try {
            if (chatResponse.getMetadata() != null && chatResponse.getMetadata().getUsage() != null) {
                return chatResponse.getMetadata().getUsage().getCompletionTokens();
            }
        } catch (Exception e) {
            // Ignore errors in token extraction
        }
        return 0;
    }

    private String extractTextFromResponse(LlmResponse response) {
        if (response.content().isPresent() && response.content().get().parts().isPresent()) {
            return response.content().get().parts().get().stream()
                    .map(part -> part.text().orElse(""))
                    .filter(text -> text != null && !text.isEmpty())
                    .findFirst()
                    .orElse("");
        }
        return "";
    }
    
}
