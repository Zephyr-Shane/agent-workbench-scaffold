package cn.szenith.ai.domain.platform.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 会话。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Conversation {

    private String id;
    private String workspaceId;
    private String agentId;
    private String title;
    private String status;
    private long lastTurnAt;
    private long createdAt;
    /** L2 结构化会话状态（JSON），见 ADR-007 */
    private String stateJson;

    public boolean isActive() {
        return KernelStatus.ACTIVE.equals(status);
    }
}
