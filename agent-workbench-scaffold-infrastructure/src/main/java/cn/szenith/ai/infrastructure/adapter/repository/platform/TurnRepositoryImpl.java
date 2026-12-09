package cn.szenith.ai.infrastructure.adapter.repository.platform;

import cn.szenith.ai.domain.platform.model.Turn;
import cn.szenith.ai.domain.platform.model.TurnAttachment;
import cn.szenith.ai.domain.platform.repository.TurnRepository;
import cn.szenith.ai.infrastructure.dao.ITurnDao;
import cn.szenith.ai.infrastructure.dao.po.TurnPO;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

@Repository
public class TurnRepositoryImpl implements TurnRepository {

    private final ITurnDao turnDao;

    public TurnRepositoryImpl(ITurnDao turnDao) {
        this.turnDao = turnDao;
    }

    @Override
    public void insert(Turn turn) {
        turnDao.insert(toPO(turn));
    }

    @Override
    public Turn findById(String workspaceId, String turnId) {
        return toModel(turnDao.findById(workspaceId, turnId));
    }

    @Override
    public int nextSeq(String workspaceId, String conversationId) {
        return turnDao.nextSeq(workspaceId, conversationId);
    }

    @Override
    public List<Turn> listByConversation(String workspaceId, String conversationId, int cursor, int limit) {
        int effectiveCursor = cursor <= 0 ? Integer.MAX_VALUE : cursor;
        List<Turn> result = new ArrayList<>();
        for (TurnPO po : turnDao.listByConversation(workspaceId, conversationId, effectiveCursor, limit)) {
            result.add(toModel(po));
        }
        return result;
    }

    @Override
    public void updateStatus(String workspaceId, String turnId, String status, long endedAt) {
        turnDao.updateStatus(workspaceId, turnId, status, endedAt);
    }

    @Override
    public void deleteByConversation(String workspaceId, String conversationId) {
        turnDao.deleteByConversation(workspaceId, conversationId);
    }

    private TurnPO toPO(Turn turn) {
        return TurnPO.builder()
                .id(turn.getId())
                .conversationId(turn.getConversationId())
                .workspaceId(turn.getWorkspaceId())
                .seq(turn.getSeq())
                .userInput(turn.getUserInput())
                .attachmentsJson(writeAttachments(turn.getAttachments()))
                .status(turn.getStatus())
                .startedAt(turn.getStartedAt())
                .endedAt(turn.getEndedAt())
                .build();
    }

    private Turn toModel(TurnPO po) {
        if (po == null) {
            return null;
        }
        return Turn.builder()
                .id(po.getId())
                .conversationId(po.getConversationId())
                .workspaceId(po.getWorkspaceId())
                .seq(po.getSeq() == null ? 0 : po.getSeq())
                .userInput(po.getUserInput())
                .attachments(readAttachments(po.getAttachmentsJson()))
                .status(po.getStatus())
                .startedAt(po.getStartedAt() == null ? 0L : po.getStartedAt())
                .endedAt(po.getEndedAt() == null ? 0L : po.getEndedAt())
                .build();
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private static String writeAttachments(java.util.List<TurnAttachment> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return null;
        }
        try {
            return JSON.writeValueAsString(attachments);
        } catch (Exception e) {
            throw new IllegalStateException("序列化轮次附件失败", e);
        }
    }

    private static java.util.List<TurnAttachment> readAttachments(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JSON.readValue(json,
                    JSON.getTypeFactory().constructCollectionType(java.util.List.class, TurnAttachment.class));
        } catch (Exception e) {
            return null;
        }
    }
}
