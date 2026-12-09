package cn.szenith.ai.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * ADK 事件持久化 PO（完整对话审计：文本/工具调用/工具结果）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdkEventPO {

    /** 自增主键（保证同会话事件顺序） */
    private Long id;
    /** 所属 ADK 会话 id */
    private String sessionId;
    /** ADK 事件 id */
    private String eventId;
    /** 调用轮次 id */
    private String invocationId;
    /** 事件作者 user/model/tool */
    private String author;
    /** 事件时间戳 epoch millis */
    private Long timestamp;
    /** ADK Event 完整 JSON */
    private String eventJson;

}
