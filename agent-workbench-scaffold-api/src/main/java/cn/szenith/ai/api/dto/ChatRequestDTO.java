package cn.szenith.ai.api.dto;

import lombok.Data;

import java.util.List;

@Data
public class ChatRequestDTO {

    private String agentId;
    private String userId;
    private String sessionId;
    private String message;
    /** 前端会话 key（可选）：用于服务端在生成完成时权威落库资产快照（platform_asset） */
    private String sessionKey;

    /** 多模态附件（图片等）：旧链路也会转成 inline data 一起发送 */
    private List<Attachment> attachments;

    // 自定义配置
    private String customBaseUrl;
    private String customApiKey;
    private String customCompletionsPath;
    private String customModel;

    /**
     * 附件：name 仅展示，模型消费 mimeType + dataBase64。
     */
    @lombok.Data
    public static class Attachment {
        private String name;
        private String mimeType;
        /** 原始字节的 base64（不含 data: 前缀） */
        private String dataBase64;
    }

}
