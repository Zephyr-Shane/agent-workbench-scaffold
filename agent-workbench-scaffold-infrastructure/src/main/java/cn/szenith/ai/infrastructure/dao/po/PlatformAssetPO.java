package cn.szenith.ai.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 会话资产历史 PO（每次 agent 生成的图表/PPT 快照，支持回看）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlatformAssetPO {

    /** 自增主键 */
    private Long id;
    /** 所属前端会话 key */
    private String sessionKey;
    /** 归属用户（guest/username） */
    private String userId;
    /** drawio/ppt */
    private String agentType;
    /** 资产类型：drawio_xml/ppt_json 等（预留扩展） */
    private String assetType;
    /** 摘要（如 12节点/8连线、页数等） */
    private String summary;
    /** 资产内容（XML/JSON） */
    private String content;
    /** 创建时间 epoch millis */
    private Long createdAt;

}
