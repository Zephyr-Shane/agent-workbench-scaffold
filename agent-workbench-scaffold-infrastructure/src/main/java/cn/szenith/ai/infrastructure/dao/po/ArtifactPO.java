package cn.szenith.ai.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 产物元数据
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ArtifactPO {

    private String id;
    private String workspaceId;
    private String conversationId;
    private String turnId;
    private String type;
    private String title;
    private Integer version;
    private String parentArtifactId;
    private String contentHash;
    private String blobKey;
    private Long size;
    private String status;
    private Long createdAt;
}
