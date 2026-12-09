package cn.szenith.ai.domain.platform.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 产物元数据；内容存放于 CAS blob。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Artifact {

    private String id;
    private String workspaceId;
    private String conversationId;
    private String turnId;
    private String type;
    /** 可读标题（历史列表 / 导出弹窗展示） */
    private String title;
    private int version;
    private String parentArtifactId;
    private String contentHash;
    private String blobKey;
    private long size;
    private String status;
    private long createdAt;
}
