package cn.szenith.ai.domain.platform.repository;

import cn.szenith.ai.domain.platform.model.Workspace;

public interface WorkspaceRepository {

    void insertIfAbsent(Workspace workspace);

    Workspace findById(String workspaceId);
}
