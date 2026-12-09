package cn.szenith.ai.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 会话
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConversationPO {

    private String id;
    private String workspaceId;
    private String agentId;
    private String title;
    private String status;
    private Long lastTurnAt;
    private Long createdAt;
    /** L2 结构化会话状态（JSON） */
    private String stateJson;
}
