package cn.szenith.ai.infrastructure.adapter.repository.platform;

import cn.szenith.ai.domain.platform.model.Artifact;
import cn.szenith.ai.domain.platform.repository.ArtifactRepository;
import cn.szenith.ai.infrastructure.dao.IArtifactDao;
import cn.szenith.ai.infrastructure.dao.po.ArtifactPO;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

@Repository
public class ArtifactRepositoryImpl implements ArtifactRepository {

    private final IArtifactDao artifactDao;

    public ArtifactRepositoryImpl(IArtifactDao artifactDao) {
        this.artifactDao = artifactDao;
    }

    @Override
    public void insert(Artifact artifact) {
        artifactDao.insert(toPO(artifact));
    }

    @Override
    public Artifact findById(String workspaceId, String artifactId) {
        return toModel(artifactDao.findById(workspaceId, artifactId));
    }

    @Override
    public Artifact findLatest(String workspaceId, String conversationId, String type) {
        return toModel(artifactDao.findLatest(workspaceId, conversationId, type));
    }

    @Override
    public List<Artifact> listByConversation(String workspaceId, String conversationId, int limit) {
        List<Artifact> result = new ArrayList<>();
        for (ArtifactPO po : artifactDao.listByConversation(workspaceId, conversationId, limit)) {
            result.add(toModel(po));
        }
        return result;
    }

    @Override
    public int deleteByConversation(String workspaceId, String conversationId) {
        return artifactDao.deleteByConversation(workspaceId, conversationId);
    }

    private ArtifactPO toPO(Artifact artifact) {
        return ArtifactPO.builder()
                .id(artifact.getId())
                .workspaceId(artifact.getWorkspaceId())
                .conversationId(artifact.getConversationId())
                .turnId(artifact.getTurnId())
                .type(artifact.getType())
                .title(artifact.getTitle())
                .version(artifact.getVersion())
                .parentArtifactId(artifact.getParentArtifactId())
                .contentHash(artifact.getContentHash())
                .blobKey(artifact.getBlobKey())
                .size(artifact.getSize())
                .status(artifact.getStatus())
                .createdAt(artifact.getCreatedAt())
                .build();
    }

    private Artifact toModel(ArtifactPO po) {
        if (po == null) {
            return null;
        }
        return Artifact.builder()
                .id(po.getId())
                .workspaceId(po.getWorkspaceId())
                .conversationId(po.getConversationId())
                .turnId(po.getTurnId())
                .type(po.getType())
                .title(po.getTitle())
                .version(po.getVersion() == null ? 1 : po.getVersion())
                .parentArtifactId(po.getParentArtifactId())
                .contentHash(po.getContentHash())
                .blobKey(po.getBlobKey())
                .size(po.getSize() == null ? 0L : po.getSize())
                .status(po.getStatus())
                .createdAt(po.getCreatedAt() == null ? 0L : po.getCreatedAt())
                .build();
    }
}
