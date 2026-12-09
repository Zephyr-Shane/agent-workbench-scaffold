package cn.szenith.ai.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 追加一轮用户输入。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KernelAppendTurnRequest {

    private String input;

    /**
     * 本轮多模态附件（图片等）。
     *
     * <p>base64 内联传输，随 turn 持久化后由运行时组装成模型的 inline data。</p>
     */
    private List<Attachment> attachments;

    // 自定义模型配置（可选，仅正式账号使用）
    private String customBaseUrl;
    private String customApiKey;
    private String customCompletionsPath;
    private String customModel;

    /**
     * 单个附件：名称仅用于展示，模型只消费 mimeType + data。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Attachment {
        private String name;
        private String mimeType;
        /** 原始字节的 base64（不含 data: 前缀） */
        private String dataBase64;
    }
}
