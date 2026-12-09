package cn.szenith.ai.infrastructure.adapter.repository.platform;

import cn.szenith.ai.domain.platform.model.Run;
import cn.szenith.ai.domain.platform.repository.RunRepository;
import cn.szenith.ai.infrastructure.dao.IRunDao;
import cn.szenith.ai.infrastructure.dao.po.RunPO;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class RunRepositoryImpl implements RunRepository {

    private final IRunDao runDao;

    public RunRepositoryImpl(IRunDao runDao) {
        this.runDao = runDao;
    }

    @Override
    public void insert(Run run) {
        runDao.insert(toPO(run));
    }

    @Override
    public Run findById(String workspaceId, String runId) {
        return toModel(runDao.findById(workspaceId, runId));
    }

    @Override
    public long nextSeq(String workspaceId, String runId) {
        runDao.incrementSeq(workspaceId, runId);
        Long seq = runDao.currentSeq(workspaceId, runId);
        return seq == null ? 0L : seq;
    }

    @Override
    public void updateStatus(String workspaceId, String runId, String status, String errorCode, long endedAt) {
        runDao.updateStatus(workspaceId, runId, status, errorCode, endedAt);
    }

    @Override
    public int cancelIfRunning(String workspaceId, String runId, long endedAt) {
        return runDao.cancelIfRunning(workspaceId, runId, endedAt);
    }

    @Override
    public int claimStart(String workspaceId, String runId, long now, long staleBefore) {
        return runDao.claimStart(workspaceId, runId, now, staleBefore);
    }

    @Override
    public int releaseStart(String workspaceId, String runId) {
        return runDao.releaseStart(workspaceId, runId);
    }

    @Override
    public List<Run> listByConversation(String workspaceId, String conversationId) {
        return runDao.listByConversation(workspaceId, conversationId).stream()
                .map(this::toModel)
                .toList();
    }

    @Override
    public List<String> listIdsByConversation(String workspaceId, String conversationId) {
        return runDao.listIdsByConversation(workspaceId, conversationId);
    }

    @Override
    public void deleteByConversation(String workspaceId, String conversationId) {
        runDao.deleteByConversation(workspaceId, conversationId);
    }

    private RunPO toPO(Run run) {
        return RunPO.builder()
                .id(run.getId())
                .turnId(run.getTurnId())
                .workspaceId(run.getWorkspaceId())
                .runtime(run.getRuntime())
                .runtimeSessionId(run.getRuntimeSessionId())
                .status(run.getStatus())
                .errorCode(run.getErrorCode())
                .lastSeq(run.getLastSeq())
                .startedAt(run.getStartedAt())
                .endedAt(run.getEndedAt())
                .build();
    }

    private Run toModel(RunPO po) {
        if (po == null) {
            return null;
        }
        return Run.builder()
                .id(po.getId())
                .turnId(po.getTurnId())
                .workspaceId(po.getWorkspaceId())
                .runtime(po.getRuntime())
                .runtimeSessionId(po.getRuntimeSessionId())
                .status(po.getStatus())
                .errorCode(po.getErrorCode())
                .lastSeq(po.getLastSeq() == null ? 0L : po.getLastSeq())
                .startedAt(po.getStartedAt() == null ? 0L : po.getStartedAt())
                .endedAt(po.getEndedAt() == null ? 0L : po.getEndedAt())
                .build();
    }
}
