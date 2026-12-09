package cn.szenith.ai.infrastructure.adapter.repository.platform;

import cn.szenith.ai.domain.platform.model.Conversation;
import cn.szenith.ai.domain.platform.repository.ConversationRepository;
import cn.szenith.ai.infrastructure.dao.IConversationDao;
import cn.szenith.ai.infrastructure.dao.po.ConversationPO;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

@Repository
public class ConversationRepositoryImpl implements ConversationRepository {

    private final IConversationDao conversationDao;

    public ConversationRepositoryImpl(IConversationDao conversationDao) {
        this.conversationDao = conversationDao;
    }

    @Override
    public void insert(Conversation conversation) {
        conversationDao.insert(toPO(conversation));
    }

    @Override
    public Conversation findById(String workspaceId, String conversationId) {
        return toModel(conversationDao.findById(workspaceId, conversationId));
    }

    @Override
    public Conversation findByIdForUpdate(String workspaceId, String conversationId) {
        return toModel(conversationDao.findByIdForUpdate(workspaceId, conversationId));
    }

    @Override
    public List<Conversation> listByWorkspace(String workspaceId, long cursor, int limit) {
        long effectiveCursor = cursor <= 0 ? Long.MAX_VALUE : cursor;
        List<Conversation> result = new ArrayList<>();
        for (ConversationPO po : conversationDao.listByWorkspace(workspaceId, effectiveCursor, limit)) {
            result.add(toModel(po));
        }
        return result;
    }

    @Override
    public void touch(String workspaceId, String conversationId, long lastTurnAt) {
        conversationDao.touch(workspaceId, conversationId, lastTurnAt);
    }

    @Override
    public void updateStatus(String workspaceId, String conversationId, String status) {
        conversationDao.updateStatus(workspaceId, conversationId, status);
    }

    @Override
    public void updateState(String workspaceId, String conversationId, String stateJson) {
        conversationDao.updateState(workspaceId, conversationId, stateJson);
    }

    @Override
    public void delete(String workspaceId, String conversationId) {
        conversationDao.delete(workspaceId, conversationId);
    }

    private ConversationPO toPO(Conversation conversation) {
        return ConversationPO.builder()
                .id(conversation.getId())
                .workspaceId(conversation.getWorkspaceId())
                .agentId(conversation.getAgentId())
                .title(conversation.getTitle())
                .status(conversation.getStatus())
                .lastTurnAt(conversation.getLastTurnAt())
                .createdAt(conversation.getCreatedAt())
                .stateJson(conversation.getStateJson())
                .build();
    }

    private Conversation toModel(ConversationPO po) {
        if (po == null) {
            return null;
        }
        return Conversation.builder()
                .id(po.getId())
                .workspaceId(po.getWorkspaceId())
                .agentId(po.getAgentId())
                .title(po.getTitle())
                .status(po.getStatus())
                .lastTurnAt(po.getLastTurnAt() == null ? 0L : po.getLastTurnAt())
                .createdAt(po.getCreatedAt() == null ? 0L : po.getCreatedAt())
                .stateJson(po.getStateJson())
                .build();
    }
}
