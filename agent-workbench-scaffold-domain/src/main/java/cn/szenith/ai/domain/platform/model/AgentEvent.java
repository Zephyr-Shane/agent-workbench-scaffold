package cn.szenith.ai.domain.platform.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Agent 事件（唯一真相，按 runId + seq 顺序重放）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentEvent {

    private Long id;
    private String runId;
    private String workspaceId;
    private long seq;
    private String type;
    private String payloadJson;
    private long createdAt;
}
