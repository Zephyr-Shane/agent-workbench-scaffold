package cn.szenith.ai.domain.platform.context;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * ContextBuilder 的输出。{@link #render()} 或 {@link ContextBuilder#render(ContextResult)}
 * 得到最终 prompt。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ContextResult {

    private String systemInstruction;
    private String userInput;
    /** 已渲染的 L2 会话状态块；被裁掉时为空串 */
    private String conversationStateBlock;
    /** 旧到新 */
    private List<String> history;
    private int estimatedTokens;
    private int budgetTokens;
    /** 各段实际消耗的估算 token */
    private Map<String, Integer> sectionTokens;
    /** 因预算被丢弃/截断的段，便于观测 */
    private List<String> dropped;
}
