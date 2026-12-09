package cn.szenith.ai.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 会话资产历史 DTO（图表/PPT 快照的保存与查询）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlatformAssetDTO {

    /** 自增主键 */
    private Long id;
    /** 所属前端会话 key */
    private String sessionKey;
    /** 归属用户 */
    private String userId;
    /** drawio/ppt */
    private String agentType;
    /** 资产类型：drawio_xml/ppt_json 等 */
    private String assetType;
    /** 摘要 */
    private String summary;
    /** 资产内容 */
    private String content;
    /** 创建时间 epoch millis */
    private Long createdAt;

}
