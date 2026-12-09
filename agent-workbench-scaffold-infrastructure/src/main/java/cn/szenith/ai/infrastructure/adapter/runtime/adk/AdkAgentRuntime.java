package cn.szenith.ai.infrastructure.adapter.runtime.adk;

import cn.szenith.ai.domain.agent.service.IChatService;
import cn.szenith.ai.domain.agent.service.chat.CustomApiConfig;
import cn.szenith.ai.domain.platform.runtime.AgentRuntime;
import cn.szenith.ai.domain.platform.runtime.RuntimeEvent;
import cn.szenith.ai.domain.platform.runtime.RuntimeRequest;
import com.google.adk.events.Event;
import io.reactivex.rxjava3.core.BackpressureStrategy;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.disposables.Disposable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ADK 运行时适配器。复用现有 ChatService 的会话/模型装配，只把 ADK Event
 * 翻译成平台事件；平台内核不感知 ADK 类型。
 */
public class AdkAgentRuntime implements AgentRuntime {

    public static final String NAME = "adk";

    private final IChatService chatService;
    private final AdkEventTranslator translator;
    private final Map<String, Disposable> active = new ConcurrentHashMap<>();

    public AdkAgentRuntime(IChatService chatService, AdkEventTranslator translator) {
        this.chatService = chatService;
        this.translator = translator;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Flowable<RuntimeEvent> run(RuntimeRequest request) {
        return Flowable.create(emitter -> {
            String sessionId = chatService.ensureSession(
                    request.getAgentId(), request.getUserId(), request.getConversationId());
            applyCustomConfig(request, sessionId);
            Flowable<Event> events = chatService.handleMessageStream(
                    request.getAgentId(), request.getUserId(), sessionId, composeInput(request),
                    toInlineData(request));

            Disposable disposable = events.subscribe(event -> {
                for (RuntimeEvent translated : translator.translate(event)) {
                    emitter.onNext(translated);
                }
            }, emitter::onError, emitter::onComplete);

            active.put(request.getRunId(), disposable);
            emitter.setCancellable(() -> {
                disposable.dispose();
                active.remove(request.getRunId());
            });
        }, BackpressureStrategy.BUFFER);
    }

    @Override
    public void cancel(String runId) {
        Disposable disposable = active.remove(runId);
        if (disposable != null) {
            disposable.dispose();
        }
    }

    private void applyCustomConfig(RuntimeRequest request, String sessionId) {
        if (isBlank(request.getCustomBaseUrl())
                && isBlank(request.getCustomApiKey())
                && isBlank(request.getCustomCompletionsPath())
                && isBlank(request.getCustomModel())) {
            return;
        }
        chatService.setSessionConfig(request.getAgentId(), request.getUserId(), sessionId,
                CustomApiConfig.builder()
                        .baseUrl(request.getCustomBaseUrl())
                        .apiKey(request.getCustomApiKey())
                        .completionsPath(request.getCustomCompletionsPath())
                        .model(request.getCustomModel())
                        .customModelSelected(!isBlank(request.getCustomModel()))
                        .build());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /**
     * 运行时附件 → ADK inline data。附件与文本一起作为同一条用户消息，
     * 因此文本仍走 {@code composeInput}，图片等以 part 追加在后面。
     */
    private static java.util.List<cn.szenith.ai.domain.agent.model.entity.ChatCommandEntity.Content.InlineData> toInlineData(
            RuntimeRequest request) {
        if (request.getAttachments() == null || request.getAttachments().isEmpty()) {
            return null;
        }
        java.util.List<cn.szenith.ai.domain.agent.model.entity.ChatCommandEntity.Content.InlineData> result =
                new java.util.ArrayList<>();
        for (RuntimeRequest.Attachment attachment : request.getAttachments()) {
            if (attachment == null || attachment.getBytes() == null || attachment.getBytes().length == 0) {
                continue;
            }
            result.add(new cn.szenith.ai.domain.agent.model.entity.ChatCommandEntity.Content.InlineData(
                    attachment.getBytes(),
                    attachment.getMimeType() == null || attachment.getMimeType().isBlank()
                            ? "application/octet-stream" : attachment.getMimeType()));
        }
        return result.isEmpty() ? null : result;
    }

    /**
     * 把 L1 上下文块拼在用户输入之前。ADK 自己维护多轮 session 历史，
     * 因此这里只注入结构化状态（L2），不重复注入历史。
     */
    private static String composeInput(RuntimeRequest request) {
        String input = request.getInput() == null ? "" : request.getInput();
        String context = request.getContextBlock();
        if (context == null || context.isBlank()) {
            return input;
        }
        return context + "\n\n[本轮请求]\n" + input;
    }
}
