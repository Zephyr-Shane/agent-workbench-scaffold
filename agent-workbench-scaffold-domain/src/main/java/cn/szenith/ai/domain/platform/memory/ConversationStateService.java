package cn.szenith.ai.domain.platform.memory;

import cn.szenith.ai.domain.platform.model.Conversation;
import cn.szenith.ai.domain.platform.repository.ConversationRepository;
import cn.szenith.ai.domain.platform.tenant.TenantContext;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Map;

/**
 * L2 会话状态的读写（ADR-007）。
 *
 * <p>状态是事件日志的投影：run 结束时由 {@code state.delta} 事件合并而来，
 * 下一轮 run 开始时读出来放进 L1 上下文。</p>
 */
public class ConversationStateService {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ConversationRepository conversationRepository;

    public ConversationStateService(ConversationRepository conversationRepository) {
        this.conversationRepository = conversationRepository;
    }

    public ConversationState load(String workspaceId, String conversationId) {
        TenantContext.verify(workspaceId);
        Conversation conversation = conversationRepository.findById(workspaceId, conversationId);
        if (conversation == null || conversation.getStateJson() == null
                || conversation.getStateJson().isBlank()) {
            return ConversationState.empty();
        }
        try {
            return JSON.readValue(conversation.getStateJson(), ConversationState.class);
        } catch (Exception e) {
            // 状态损坏不应阻塞对话，退化为空状态
            return ConversationState.empty();
        }
    }

    /**
     * 应用一条 state.delta 并落库，返回合并后的状态。
     */
    public ConversationState applyDelta(String workspaceId, String conversationId, long seq, Map<String, Object> delta) {
        TenantContext.verify(workspaceId);
        ConversationState merged = ConversationStateMerger.merge(load(workspaceId, conversationId), seq, delta);
        save(workspaceId, conversationId, merged);
        return merged;
    }

    public void save(String workspaceId, String conversationId, ConversationState state) {
        TenantContext.verify(workspaceId);
        try {
            conversationRepository.updateState(workspaceId, conversationId, JSON.writeValueAsString(state));
        } catch (Exception e) {
            throw new IllegalStateException("会话状态序列化失败", e);
        }
    }
}
