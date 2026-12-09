package cn.szenith.ai.domain.platform.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 一轮用户输入携带的附件（持久化形态）。
 *
 * <p>与 {@code platform_asset} 的产物不同：这里是用户输入，随 turn 一起落库，
 * 供运行时在 start 时重新组装成模型的 inline data。使用 base64 存储，
 * 避免引入额外对象存储依赖。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TurnAttachment {

    /** 原始文件名（仅展示） */
    private String name;
    /** MIME 类型，如 image/png */
    private String mimeType;
    /** 原始字节的 base64（不含 data: 前缀） */
    private String dataBase64;
}
