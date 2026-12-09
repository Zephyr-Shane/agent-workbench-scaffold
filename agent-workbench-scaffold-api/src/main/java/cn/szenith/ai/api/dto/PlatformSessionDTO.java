package cn.szenith.ai.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 会话记录（持久化）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlatformSessionDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 前端会话 id */
    private String sessionKey;
    /** 归属用户：guest 或正式账号 username */
    private String userId;
    /** guest | official */
    private String userType;
    /** drawio | ppt */
    private String agentType;
    /** 智能体 id */
    private String agentId;
    /** ADK 后端会话 id */
    private String backendSessionId;
    /** 会话标题 */
    private String title;
    /** 聊天记录 JSON */
    private String messagesJson;
    /** Draw.io 图表 XML */
    private String drawioXml;
    /** 关联的内核 conversation id（前端本地缓存），删除会话时用于级联清理 */
    private String kernelConversationId;
    /** 画布手动微调时间戳(毫秒)；有值表示当前画布是独立于对话产物的最新版本 */
    private Long manualEditedAt;
    /** PPT 数据 JSON */
    private String pptJson;
    /** 前端最后修改时间戳(毫秒) */
    private Long lastModified;

}
