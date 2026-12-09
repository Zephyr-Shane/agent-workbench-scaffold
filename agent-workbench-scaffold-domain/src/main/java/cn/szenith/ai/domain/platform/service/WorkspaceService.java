package cn.szenith.ai.domain.platform.service;

import cn.szenith.ai.domain.platform.model.Workspace;
import cn.szenith.ai.domain.platform.repository.WorkspaceRepository;

/**
 * 租户初始化。P1 的 workspaceId 由 userId 派生，首次使用时懒创建。
 */
public class WorkspaceService {

    private final WorkspaceRepository workspaceRepository;

    public WorkspaceService(WorkspaceRepository workspaceRepository) {
        this.workspaceRepository = workspaceRepository;
    }

    public Workspace ensure(String workspaceId, String ownerId) {
        Workspace existing = workspaceRepository.findById(workspaceId);
        if (existing != null) {
            return existing;
        }
        Workspace workspace = Workspace.builder()
                .id(workspaceId)
                .name(workspaceId)
                .ownerId(ownerId)
                .plan("free")
                .createdAt(System.currentTimeMillis())
                .build();
        workspaceRepository.insertIfAbsent(workspace);
        return workspace;
    }
}
