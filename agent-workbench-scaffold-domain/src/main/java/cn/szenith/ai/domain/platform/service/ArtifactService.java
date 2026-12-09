package cn.szenith.ai.domain.platform.service;

import cn.szenith.ai.domain.platform.artifact.BlobStore;
import cn.szenith.ai.domain.platform.model.Artifact;
import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.repository.ArtifactRepository;
import cn.szenith.ai.domain.platform.tenant.TenantContext;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * 产物服务：内容 CAS 去重 + 元数据版本 DAG。
 */
public class ArtifactService {

    private final ArtifactRepository artifactRepository;
    private final BlobStore blobStore;

    public ArtifactService(ArtifactRepository artifactRepository, BlobStore blobStore) {
        this.artifactRepository = artifactRepository;
        this.blobStore = blobStore;
    }

    public Artifact save(String workspaceId, String conversationId, String turnId,
                         String type, String title, String content) {
        TenantContext.verify(workspaceId);
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        String hash = sha256(bytes);
        String blobKey = blobStore.put(hash, bytes);

        Artifact latest = artifactRepository.findLatest(workspaceId, conversationId, type);
        int version = latest == null ? 1 : latest.getVersion() + 1;

        Artifact artifact = Artifact.builder()
                .id(UUID.randomUUID().toString())
                .workspaceId(workspaceId)
                .conversationId(conversationId)
                .turnId(turnId)
                .type(type)
                .title(title)
                .version(version)
                .parentArtifactId(latest == null ? null : latest.getId())
                .contentHash(hash)
                .blobKey(blobKey)
                .size(bytes.length)
                .status(KernelStatus.READY)
                .createdAt(System.currentTimeMillis())
                .build();
        artifactRepository.insert(artifact);
        return artifact;
    }

    public Artifact get(String workspaceId, String artifactId) {
        TenantContext.verify(workspaceId);
        return artifactRepository.findById(workspaceId, artifactId);
    }

    /**
     * 删除会话下所有产物元数据。
     *
     * <p>blob 内容按内容 hash 去重共享，可能被其它会话引用，因此只删元数据，不删 blob。</p>
     */
    public int deleteByConversation(String workspaceId, String conversationId) {
        TenantContext.verify(workspaceId);
        if (conversationId == null || conversationId.isBlank()) {
            return 0;
        }
        return artifactRepository.deleteByConversation(workspaceId, conversationId);
    }

    public String readContent(String workspaceId, String artifactId) {
        Artifact artifact = get(workspaceId, artifactId);
        if (artifact == null) {
            return null;
        }
        byte[] bytes = blobStore.get(artifact.getBlobKey());
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    public List<Artifact> list(String workspaceId, String conversationId, int limit) {
        TenantContext.verify(workspaceId);
        return artifactRepository.listByConversation(workspaceId, conversationId, limit);
    }

    static String sha256(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
