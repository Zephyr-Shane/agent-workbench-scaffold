package cn.szenith.ai.domain.platform.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 一次 Turn 在某个 Runtime 上的执行。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Run {

    private String id;
    private String turnId;
    private String workspaceId;
    private String runtime;
    private String runtimeSessionId;
    private String status;
    private String errorCode;
    private long lastSeq;
    private long startedAt;
    private long endedAt;
}
