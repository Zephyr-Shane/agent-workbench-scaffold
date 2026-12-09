package cn.szenith.ai.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * ADK 会话持久化 PO（短期记忆）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdkSessionPO {

    /** ADK sessionId（全局唯一） */
    private String id;
    /** 应用名（智能体 appName） */
    private String appName;
    /** ADK 会话归属用户 */
    private String userId;
    /** 会话状态 JSON */
    private String stateJson;
    /** 创建时间 epoch millis */
    private Long createdAt;
    /** 最后更新时间 epoch millis */
    private Long lastUpdateTime;

}
