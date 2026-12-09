package cn.szenith.ai.domain.packs.drawio.runtime;

import cn.szenith.ai.domain.packs.drawio.DrawioPipeline;
import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.runtime.AgentRuntime;
import cn.szenith.ai.domain.platform.runtime.RuntimeEvent;
import cn.szenith.ai.domain.platform.runtime.RuntimeRequest;
import io.reactivex.rxjava3.core.BackpressureStrategy;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.disposables.Disposable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DrawIO 场景运行时：包装任意 {@link AgentRuntime}（通常是 ADK），
 * 累积文本输出，在结束时把语义图转换为服务端生成的 XML 产物。
 *
 * <p>模型不再直接决定 XML 与坐标；即使模型仍输出旧格式，也只取语义部分。</p>
 */
public class DrawioRuntime implements AgentRuntime {

    public static final String NAME = "drawio";

    private static final Pattern CHAT_TYPE =
            Pattern.compile("\"type\"\\s*:\\s*\"(chat|user|assistant)\"");

    private final AgentRuntime delegate;
    private final DrawioPipeline pipeline;
    private final String name;
    private final Map<String, Disposable> active = new ConcurrentHashMap<>();

    public DrawioRuntime(AgentRuntime delegate) {
        this(delegate, new DrawioPipeline(), NAME);
    }

    public DrawioRuntime(AgentRuntime delegate, DrawioPipeline pipeline) {
        this(delegate, pipeline, NAME);
    }

    public DrawioRuntime(AgentRuntime delegate, DrawioPipeline pipeline, String name) {
        this.delegate = delegate;
        this.pipeline = pipeline;
        this.name = name;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Flowable<RuntimeEvent> run(RuntimeRequest request) {
        return Flowable.create(emitter -> {
            // 按 agent（author）分别累积文本。工作流里 analyst/drawer/reviewer 会依次输出，
            // 若全部拼在一起，reviewer 的修正会和 drawer 的初稿混在一起。
            // 结束时从后往前找「最后一个能解析出非空图」的 agent，等价于「以修正结果为准」。
            Map<String, StringBuilder> textByAuthor = new LinkedHashMap<>();
            List<String> authorOrder = new ArrayList<>();
            boolean[] failed = {false};

            Disposable disposable = delegate.run(request).subscribe(event -> {
                if (KernelStatus.EVENT_TEXT_DELTA.equals(event.getType())) {
                    Map<String, Object> payload = event.getPayload();
                    Object content = payload == null ? null : payload.get("content");
                    if (content != null) {
                        String author = payload.get("author") == null ? "" : String.valueOf(payload.get("author"));
                        if (!textByAuthor.containsKey(author)) {
                            textByAuthor.put(author, new StringBuilder());
                            authorOrder.add(author);
                        }
                        textByAuthor.get(author).append(content);
                    }
                }
                if (KernelStatus.EVENT_RUN_FAILED.equals(event.getType())) {
                    failed[0] = true;
                }
                if (KernelStatus.EVENT_RUN_COMPLETED.equals(event.getType())) {
                    return; // 由本包装器在产物生成后统一发出
                }
                emitter.onNext(event);
            }, emitter::onError, () -> {
                try {
                    // 知识问答 / 闲聊：analyst 会输出 {"type":"chat", ...}，
                    // 这时即使后续 agent 误画了一张图，也不应该覆盖文字回答。
                    String chatAnswer = findChatAnswer(textByAuthor, authorOrder);
                    if (!failed[0] && chatAnswer == null) {
                        DrawioPipeline.Result selected = pickDiagramOutput(textByAuthor, authorOrder);
                        if (selected != null) {
                            emitArtifact(emitter, request, selected);
                        }
                    }
                    emitter.onNext(RuntimeEvent.builder()
                            .type(KernelStatus.EVENT_RUN_COMPLETED)
                            .payload(Map.of("status", "ok"))
                            .build());
                    emitter.onComplete();
                } catch (Throwable error) {
                    // 校验失败 / XML 生成失败必须让 run 进入 FAILED，而不是静默成功
                    emitter.onError(error);
                }
            });

            active.put(request.getRunId(), disposable);
            emitter.setCancellable(() -> {
                disposable.dispose();
                active.remove(request.getRunId());
            });
        }, BackpressureStrategy.BUFFER);
    }

    /**
     * 从各 agent 文本里找知识问答/澄清回答。
     *
     * <p>约定：非绘图意图由 analyst 输出一行
     * {@code {"type":"chat","content":"..."}}，drawer / reviewer 原样透传。
     * 这里从后往前找，优先取 reviewer 透传的最终版本。</p>
     */
    private String findChatAnswer(Map<String, StringBuilder> textByAuthor, List<String> authorOrder) {
        for (int i = authorOrder.size() - 1; i >= 0; i--) {
            String answer = extractChatAnswer(textByAuthor.get(authorOrder.get(i)).toString());
            if (answer != null) {
                return answer;
            }
        }
        return null;
    }

    private String extractChatAnswer(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        // 模型经常在 content 里直接写未转义的中文引号（如 “幻觉”），
        // 让整段 JSON 不合法；严格解析失败后退化到「第一个引号 ~ 最后一个引号」。
        Matcher typeMatcher = CHAT_TYPE.matcher(text);
        while (typeMatcher.find()) {
            int keyIndex = text.indexOf("\"content\"", typeMatcher.end());
            if (keyIndex < 0) {
                continue;
            }
            int colonIndex = text.indexOf(':', keyIndex);
            if (colonIndex < 0) {
                continue;
            }
            int start = text.indexOf('"', colonIndex + 1);
            int end = text.lastIndexOf('"');
            if (start < 0 || end <= start) {
                continue;
            }
            String answer = unescapeJson(text.substring(start + 1, end)).trim();
            if (!answer.isBlank()) {
                return answer;
            }
        }
        return null;
    }

    private String unescapeJson(String body) {
        StringBuilder result = new StringBuilder(body.length());
        for (int i = 0; i < body.length(); i++) {
            char current = body.charAt(i);
            if (current != '\\' || i + 1 >= body.length()) {
                result.append(current);
                continue;
            }
            char next = body.charAt(++i);
            switch (next) {
                case 'n' -> result.append('\n');
                case 'r' -> result.append('\r');
                case 't' -> result.append('\t');
                case '"' -> result.append('"');
                case '\\' -> result.append('\\');
                case '/' -> result.append('/');
                case 'u' -> {
                    if (i + 4 < body.length()) {
                        try {
                            result.append((char) Integer.parseInt(body.substring(i + 1, i + 5), 16));
                            i += 4;
                            continue;
                        } catch (NumberFormatException ignored) {
                            // 非法 unicode 转义按原样保留
                        }
                    }
                    result.append("\\u");
                }
                default -> result.append(next);
            }
        }
        return result.toString();
    }

    /**
     * 选出生效的语义图输出：从后往前取第一个「能解析出节点且通过校验」的 agent 文本。
     *
     * <p>reviewer 的修正未必合法（例如沿用了保留 id 0/1，或引用了不存在的节点），
     * 这时不能让整轮失败，而应退回上一份可用的图（通常是 drawer 的初稿）。
     * 只有在所有候选都不合法时才把第一个候选的错误抛出去，便于定位问题。</p>
     */
    private DrawioPipeline.Result pickDiagramOutput(Map<String, StringBuilder> textByAuthor, List<String> authorOrder) {
        RuntimeException firstFailure = null;
        for (int i = authorOrder.size() - 1; i >= 0; i--) {
            String candidate = textByAuthor.get(authorOrder.get(i)).toString();
            if (candidate.isBlank() || pipeline.parse(candidate).isEmpty()) {
                continue;
            }
            try {
                return pipeline.build(candidate);
            } catch (RuntimeException error) {
                // 记住最新的（优先级最高的）失败原因，全部不可用时再抛出
                if (firstFailure == null) {
                    firstFailure = error;
                }
            }
        }
        if (firstFailure != null) {
            throw firstFailure;
        }
        return null;
    }

    @Override
    public void cancel(String runId) {
        Disposable disposable = active.remove(runId);
        if (disposable != null) {
            disposable.dispose();
        }
        delegate.cancel(runId);
    }

    private void emitArtifact(io.reactivex.rxjava3.core.FlowableEmitter<RuntimeEvent> emitter,
                              RuntimeRequest request,
                              DrawioPipeline.Result result) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "drawio_xml");
        payload.put("summary", "DrawIO 图：" + result.graph().nodeCount() + " 节点 / "
                + result.graph().edgeCount() + " 连线");
        payload.put("content", result.xml());
        payload.put("nodeCount", result.graph().nodeCount());
        payload.put("edgeCount", result.graph().edgeCount());
        payload.put("conversationId", request.getConversationId());
        payload.put("turnId", request.getTurnId());
        String title = sanitizeTitle(result.graph().getTitle());
        if (title != null) {
            payload.put("title", title);
        }
        emitter.onNext(RuntimeEvent.builder()
                .type(KernelStatus.EVENT_ARTIFACT_CREATED)
                .payload(payload)
                .build());

        // L2 会话状态：把「当前这张图」的结构化语义投影进 conversation.state。
        // 只带节点/连线语义，不带 XML 与坐标；版本号由平台分配后补写（见 RunService.handleEvent）。
        emitter.onNext(RuntimeEvent.builder()
                .type(KernelStatus.EVENT_STATE_DELTA)
                .payload(Map.of("graph", graphSummary(result.graph())))
                .build());
    }

    /**
     * 标题只用于展示，限制长度并去掉模型偶尔带出的引号/句末标点。
     * 超长时直接截断，不追加省略号——卡片本身是两行布局。
     */
    private String sanitizeTitle(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String title = raw.replaceAll("\\s+", " ").trim()
                .replaceAll("^[\"'“”‘’]+|[\"'“”‘’]+$", "")
                .replaceAll("[，,。；;：:]+$", "")
                .trim();
        if (title.isEmpty()) {
            return null;
        }
        return title.length() > 24 ? title.substring(0, 24) : title;
    }

    /**
     * 图模型摘要：下一轮只读这个，而不是整份 XML。
     */
    private Map<String, Object> graphSummary(cn.szenith.ai.domain.packs.drawio.model.DiagramGraph graph) {
        java.util.List<Map<String, Object>> nodes = new java.util.ArrayList<>();
        for (cn.szenith.ai.domain.packs.drawio.model.DiagramNode node : graph.nodes()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", node.getId());
            item.put("label", node.getLabel());
            item.put("shape", node.getShape());
            nodes.add(item);
        }
        java.util.List<Map<String, Object>> edges = new java.util.ArrayList<>();
        for (cn.szenith.ai.domain.packs.drawio.model.DiagramEdge edge : graph.edges()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", edge.getId());
            item.put("from", edge.getSource());
            item.put("to", edge.getTarget());
            item.put("label", edge.getLabel());
            edges.add(item);
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("nodes", nodes);
        summary.put("edges", edges);
        summary.put("nodeCount", graph.nodeCount());
        summary.put("edgeCount", graph.edgeCount());
        return summary;
    }
}
