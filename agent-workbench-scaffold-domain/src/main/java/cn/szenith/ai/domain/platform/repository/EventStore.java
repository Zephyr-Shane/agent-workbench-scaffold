package cn.szenith.ai.domain.platform.repository;

import cn.szenith.ai.domain.platform.model.AgentEvent;

import java.util.List;

/**
 * 事件存储（唯一真相）。append 必须在数据库事务内完成 seq 分配与写入。
 */
public interface EventStore {

    AgentEvent append(String workspaceId, String runId, String type, String payloadJson);

    List<AgentEvent> readFromSeq(String workspaceId, String runId, long fromSeq, int limit);

    /** 删除会话下所有 run 的事件（级联清理会话时使用）。 */
    int deleteByRunIds(String workspaceId, List<String> runIds);
}
