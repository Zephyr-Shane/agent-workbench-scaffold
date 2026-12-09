package cn.szenith.ai.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Agent 事件
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentEventPO {

    private Long id;
    private String runId;
    private String workspaceId;
    private Long seq;
    private String type;
    private String payloadJson;
    private Long createdAt;
}
