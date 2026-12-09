package cn.szenith.ai.domain.platform.repository;

import cn.szenith.ai.domain.platform.model.Artifact;

import java.util.List;

public interface ArtifactRepository {

    void insert(Artifact artifact);

    Artifact findById(String workspaceId, String artifactId);

    Artifact findLatest(String workspaceId, String conversationId, String type);

    List<Artifact> listByConversation(String workspaceId, String conversationId, int limit);

    int deleteByConversation(String workspaceId, String conversationId);
}
