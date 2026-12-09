package cn.szenith.ai.domain.packs.drawio.validator;

/**
 * 语义图校验失败。code 用于前端/日志稳定识别，message 面向用户。
 */
public class DiagramValidationException extends RuntimeException {

    private final String code;

    public DiagramValidationException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
