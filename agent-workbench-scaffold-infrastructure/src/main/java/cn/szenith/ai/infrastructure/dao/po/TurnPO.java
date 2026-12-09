package cn.szenith.ai.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 轮次
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TurnPO {

    private String id;
    private String conversationId;
    private String workspaceId;
    private Integer seq;
    private String userInput;
    /** 本轮附件 JSON（多模态），无附件为 null */
    private String attachmentsJson;
    private String status;
    private Long startedAt;
    private Long endedAt;
}
