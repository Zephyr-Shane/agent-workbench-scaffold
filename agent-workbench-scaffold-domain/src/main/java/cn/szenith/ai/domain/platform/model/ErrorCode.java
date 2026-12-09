package cn.szenith.ai.domain.platform.model;

import cn.szenith.ai.domain.packs.drawio.validator.DiagramValidationException;
import cn.szenith.ai.domain.platform.runtime.RunBudgetExceededException;

/**
 * 稳定的错误码。前端按 code 展示，不要依赖 message 文案。
 *
 * <p>新增错误码只追加、不复用；code 一旦对外发布即视为契约（INV-07）。</p>
 */
public enum ErrorCode {

    /** 未归类的运行时异常 */
    RUNTIME_ERROR("RUNTIME_ERROR", "运行失败，请稍后重试"),
    /** 超出 RunBudget 的任一维度 */
    BUDGET_EXCEEDED("BUDGET_EXCEEDED", "本轮超出资源预算，已终止"),
    /** run 关联的 turn 不存在（数据不一致） */
    TURN_NOT_FOUND("TURN_NOT_FOUND", "本轮对话不存在"),
    /** run 指定的 runtime 未装配 */
    RUNTIME_NOT_FOUND("RUNTIME_NOT_FOUND", "智能体运行时不可用"),
    /** 模型没有输出任何图节点 */
    EMPTY_GRAPH("EMPTY_GRAPH", "没有解析到图表内容，请补充更明确的描述"),
    /** 节点数超限 */
    TOO_MANY_NODES("TOO_MANY_NODES", "节点数量过多，请拆分图表"),
    /** 连线数超限 */
    TOO_MANY_EDGES("TOO_MANY_EDGES", "连线数量过多，请拆分图表"),
    /** 节点 id 为空 */
    BLANK_NODE_ID("BLANK_NODE_ID", "存在缺少 id 的节点"),
    /** 节点 id 占用了保留值 */
    RESERVED_NODE_ID("RESERVED_NODE_ID", "节点 id 不能使用 0 或 1"),
    /** 节点标签过长 */
    LABEL_TOO_LONG("LABEL_TOO_LONG", "存在过长的节点名称"),
    /** 连线端点不存在 */
    DANGLING_EDGE("DANGLING_EDGE", "存在指向不存在节点的连线"),
    /** 自环 */
    SELF_LOOP("SELF_LOOP", "存在首尾相同的连线");

    private final String code;
    private final String userMessage;

    ErrorCode(String code, String userMessage) {
        this.code = code;
        this.userMessage = userMessage;
    }

    public String code() {
        return code;
    }

    public String userMessage() {
        return userMessage;
    }

    /**
     * 把异常映射为稳定错误码。沿 cause 链查找，避免被包装层吞掉。
     */
    public static ErrorCode from(Throwable error) {
        Throwable cursor = error;
        while (cursor != null) {
            if (cursor instanceof RunBudgetExceededException) {
                return BUDGET_EXCEEDED;
            }
            if (cursor instanceof DiagramValidationException validation) {
                ErrorCode mapped = byCode(validation.getCode());
                return mapped == null ? RUNTIME_ERROR : mapped;
            }
            cursor = cursor.getCause();
        }
        return RUNTIME_ERROR;
    }

    public static ErrorCode byCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        for (ErrorCode value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return null;
    }
}
