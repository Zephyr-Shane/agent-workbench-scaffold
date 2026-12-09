package cn.szenith.ai.domain.platform.runtime;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 运行时请求。只传必要上下文，不暴露平台内部对象。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RuntimeRequest {

    private String workspaceId;
    private String userId;
    private String conversationId;
    private String turnId;
    private String runId;
    private String agentId;
    private String input;

    /**
     * 本轮多模态附件（图片等）。由运行时组装成模型的 inline data，
     * 与文本输入一起作为同一条用户消息发送。
     */
    private java.util.List<Attachment> attachments;

    /**
     * 本轮自定义模型配置。仅 ADK 适配器使用；平台不解析、不落库。
     */
    private String customBaseUrl;
    private String customApiKey;
    private String customCompletionsPath;
    private String customModel;

    /**
     * 本轮预算。由平台按配置注入，运行时装饰器强制执行；null 视为不限制。
     */
    private RunBudget budget;

    /**
     * L1 工作上下文（L2 会话状态等），由 {@code ContextBuilder} 生成。
     * 运行时自行决定如何注入；ADK 适配器会把它放在用户输入之前。
     */
    private String contextBlock;
    /** 本次上下文估算 token，用于观测 */
    private int contextTokens;

    /**
     * 单个附件。只保留运行时需要的字节与类型，不暴露平台对象。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Attachment {
        private String name;
        private String mimeType;
        private byte[] bytes;
    }
}
