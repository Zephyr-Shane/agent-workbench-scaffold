package cn.szenith.ai.domain.platform.context;

import cn.szenith.ai.domain.platform.memory.ConversationState;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * ContextBuilder 的输入。
 *
 * <p>历史轮次按「新到旧」传入，便于按预算从新到旧填充。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ContextRequest {

    private String systemInstruction;
    private String userInput;
    private ConversationState conversationState;
    /** 新到旧的历史轮次（已渲染成文本） */
    private List<String> historyNewestFirst;
    /** token 预算；<=0 表示不限制 */
    private int maxTokens;
}
