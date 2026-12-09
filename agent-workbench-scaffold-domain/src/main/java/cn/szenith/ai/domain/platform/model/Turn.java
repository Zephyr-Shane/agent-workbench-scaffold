package cn.szenith.ai.domain.platform.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 一次用户输入 + Agent 执行。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Turn {

    private String id;
    private String conversationId;
    private String workspaceId;
    private int seq;
    private String userInput;
    private String status;
    private long startedAt;
    private long endedAt;
    /** 本轮多模态附件；无附件时为 null */
    private java.util.List<TurnAttachment> attachments;
}
