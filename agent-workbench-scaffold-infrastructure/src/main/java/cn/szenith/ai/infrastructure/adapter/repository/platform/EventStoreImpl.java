package cn.szenith.ai.infrastructure.adapter.repository.platform;

import cn.szenith.ai.domain.platform.model.AgentEvent;
import cn.szenith.ai.domain.platform.repository.EventStore;
import cn.szenith.ai.domain.platform.repository.RunRepository;
import cn.szenith.ai.infrastructure.dao.IAgentEventDao;
import cn.szenith.ai.infrastructure.dao.po.AgentEventPO;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 事件存储实现。
 *
 * <p>{@code seq} 通过 {@code run.last_seq} 原子自增分配；分配与写入在同一事务内完成，
 * 保证同一 run 的事件严格递增且不重号。</p>
 */
@Repository
public class EventStoreImpl implements EventStore {

    private final IAgentEventDao agentEventDao;
    private final RunRepository runRepository;

    public EventStoreImpl(IAgentEventDao agentEventDao, RunRepository runRepository) {
        this.agentEventDao = agentEventDao;
        this.runRepository = runRepository;
    }

    @Override
    @Transactional
    public AgentEvent append(String workspaceId, String runId, String type, String payloadJson) {
        long seq = runRepository.nextSeq(workspaceId, runId);
        long now = System.currentTimeMillis();
        AgentEventPO po = AgentEventPO.builder()
                .runId(runId)
                .workspaceId(workspaceId)
                .seq(seq)
                .type(type)
                .payloadJson(payloadJson)
                .createdAt(now)
                .build();
        agentEventDao.insert(po);
        return AgentEvent.builder()
                .runId(runId)
                .workspaceId(workspaceId)
                .seq(seq)
                .type(type)
                .payloadJson(payloadJson)
                .createdAt(now)
                .build();
    }

    @Override
    public List<AgentEvent> readFromSeq(String workspaceId, String runId, long fromSeq, int limit) {
        List<AgentEvent> result = new ArrayList<>();
        for (AgentEventPO po : agentEventDao.readFromSeq(workspaceId, runId, fromSeq, limit)) {
            result.add(AgentEvent.builder()
                    .id(po.getId())
                    .runId(po.getRunId())
                    .workspaceId(po.getWorkspaceId())
                    .seq(po.getSeq() == null ? 0L : po.getSeq())
                    .type(po.getType())
                    .payloadJson(po.getPayloadJson())
                    .createdAt(po.getCreatedAt() == null ? 0L : po.getCreatedAt())
                    .build());
        }
        return result;
    }

    @Override
    public int deleteByRunIds(String workspaceId, List<String> runIds) {
        if (runIds == null || runIds.isEmpty()) {
            return 0;
        }
        return agentEventDao.deleteByRunIds(workspaceId, runIds);
    }
}
