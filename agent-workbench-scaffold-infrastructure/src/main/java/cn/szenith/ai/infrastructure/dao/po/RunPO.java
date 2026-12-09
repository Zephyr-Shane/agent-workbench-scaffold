package cn.szenith.ai.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 运行
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RunPO {

    private String id;
    private String turnId;
    private String workspaceId;
    private String runtime;
    private String runtimeSessionId;
    private String status;
    private String errorCode;
    private Long lastSeq;
    private Long startedAt;
    private Long endedAt;
}
