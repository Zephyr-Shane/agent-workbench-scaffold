package cn.szenith.ai.domain.platform.repository;

import cn.szenith.ai.domain.platform.model.Run;

import java.util.List;

public interface RunRepository {

    void insert(Run run);

    Run findById(String workspaceId, String runId);

    /**
     * 原子分配下一个事件 seq：UPDATE run SET last_seq = last_seq + 1，再读取。
     */
    long nextSeq(String workspaceId, String runId);

    void updateStatus(String workspaceId, String runId, String status, String errorCode, long endedAt);

    /**
     * 抢占启动权：只有把 {@code start_claimed_at} 从 NULL 写成时间戳的那一次请求返回 1。
     * 用于保证同一 run 的 start 幂等（并发 / 重复调用只执行一次）。
     *
     * @param staleBefore 早于该时间的启动权视为失效（进程崩溃后允许重试）
     */
    int claimStart(String workspaceId, String runId, long now, long staleBefore);

    /**
     * 释放启动权（启动过程中出现异常时回滚，允许重试）。
     */
    int releaseStart(String workspaceId, String runId);

    /**
     * 仅当状态为 RUNNING 时取消，返回受影响行数。
     */
    int cancelIfRunning(String workspaceId, String runId, long endedAt);

    /**
     * 会话下所有 run（按 turn 关联），用于批量投影指标。
     */
    List<Run> listByConversation(String workspaceId, String conversationId);

    /** 会话下所有 run id，用于级联清理事件日志。 */
    List<String> listIdsByConversation(String workspaceId, String conversationId);

    void deleteByConversation(String workspaceId, String conversationId);
}
