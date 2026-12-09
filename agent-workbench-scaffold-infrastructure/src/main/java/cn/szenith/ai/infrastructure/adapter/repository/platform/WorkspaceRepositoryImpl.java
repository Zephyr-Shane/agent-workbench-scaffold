package cn.szenith.ai.infrastructure.adapter.repository.platform;

import cn.szenith.ai.domain.platform.model.Workspace;
import cn.szenith.ai.domain.platform.repository.WorkspaceRepository;
import cn.szenith.ai.infrastructure.dao.IWorkspaceDao;
import cn.szenith.ai.infrastructure.dao.po.WorkspacePO;
import org.springframework.stereotype.Repository;

@Repository
public class WorkspaceRepositoryImpl implements WorkspaceRepository {

    private final IWorkspaceDao workspaceDao;

    public WorkspaceRepositoryImpl(IWorkspaceDao workspaceDao) {
        this.workspaceDao = workspaceDao;
    }

    @Override
    public void insertIfAbsent(Workspace workspace) {
        workspaceDao.insertIfAbsent(WorkspacePO.builder()
                .id(workspace.getId())
                .name(workspace.getName())
                .ownerId(workspace.getOwnerId())
                .plan(workspace.getPlan())
                .createdAt(workspace.getCreatedAt())
                .build());
    }

    @Override
    public Workspace findById(String workspaceId) {
        WorkspacePO po = workspaceDao.findById(workspaceId);
        return po == null ? null : Workspace.builder()
                .id(po.getId())
                .name(po.getName())
                .ownerId(po.getOwnerId())
                .plan(po.getPlan())
                .createdAt(po.getCreatedAt() == null ? 0L : po.getCreatedAt())
                .build();
    }
}
