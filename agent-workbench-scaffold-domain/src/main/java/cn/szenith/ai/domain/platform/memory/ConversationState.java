package cn.szenith.ai.domain.platform.memory;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * L2 结构化会话状态（ADR-007）。
 *
 * <p>只保存「下一轮真正需要的事实」，不是聊天记录。典型内容：</p>
 * <ul>
 *   <li>{@code summary}：到目前为止的需求摘要；</li>
 *   <li>{@code facts}：稳定事实，如「图表类型=流程图」「语言=中文」；</li>
 *   <li>{@code pendingTasks}：还没完成的待办，如「补充审批人节点」；</li>
 *   <li>{@code artifacts}：最近一次产物的结构摘要，如节点数、连线数、版本。</li>
 * </ul>
 *
 * <p>状态由 {@code state.delta} 事件增量合并（见 {@link ConversationStateMerger}），
 * 事件日志仍是唯一真相，这里只是投影。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ConversationState {

    private String summary;
    private Map<String, String> facts;
    private List<String> pendingTasks;
    /** type -> 摘要（version / nodeCount / edgeCount / summary 等） */
    private Map<String, Map<String, Object>> artifacts;
    /** 当前图模型的语义摘要（nodes/edges），下一轮只读这个而不是整份 XML */
    private Map<String, Object> graph;
    private long lastSeq;
    private long updatedAt;

    public static ConversationState empty() {
        return ConversationState.builder()
                .summary("")
                .facts(new LinkedHashMap<>())
                .pendingTasks(new ArrayList<>())
                .artifacts(new LinkedHashMap<>())
                .graph(null)
                .lastSeq(0L)
                .updatedAt(0L)
                .build();
    }

    /**
     * 是否有可用内容。
     *
     * <p>刻意不用 {@code isEmpty()}：Jackson 会把它当成 bean 属性序列化成 {@code "empty":false}，
     * 反序列化时没有对应 setter，导致状态读回失败。</p>
     */
    public boolean hasContent() {
        return (summary != null && !summary.isBlank())
                || (facts != null && !facts.isEmpty())
                || (pendingTasks != null && !pendingTasks.isEmpty())
                || (artifacts != null && !artifacts.isEmpty())
                || (graph != null && !graph.isEmpty());
    }
}
