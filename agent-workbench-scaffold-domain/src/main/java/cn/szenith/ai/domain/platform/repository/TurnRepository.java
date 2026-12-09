package cn.szenith.ai.domain.platform.repository;

import cn.szenith.ai.domain.platform.model.Turn;

import java.util.List;

public interface TurnRepository {

    void insert(Turn turn);

    Turn findById(String workspaceId, String turnId);

    int nextSeq(String workspaceId, String conversationId);

    List<Turn> listByConversation(String workspaceId, String conversationId, int cursor, int limit);

    void updateStatus(String workspaceId, String turnId, String status, long endedAt);

    void deleteByConversation(String workspaceId, String conversationId);
}
