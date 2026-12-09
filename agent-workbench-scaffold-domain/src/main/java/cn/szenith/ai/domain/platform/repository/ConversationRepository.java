package cn.szenith.ai.domain.platform.repository;

import cn.szenith.ai.domain.platform.model.Conversation;

import java.util.List;

public interface ConversationRepository {

    void insert(Conversation conversation);

    Conversation findById(String workspaceId, String conversationId);

    /** 加行锁读取，用于分配 turn seq。 */
    Conversation findByIdForUpdate(String workspaceId, String conversationId);

    List<Conversation> listByWorkspace(String workspaceId, long cursor, int limit);

    void touch(String workspaceId, String conversationId, long lastTurnAt);

    void updateStatus(String workspaceId, String conversationId, String status);

    /** 写入 L2 结构化会话状态（JSON）。 */
    void updateState(String workspaceId, String conversationId, String stateJson);

    /** 删除会话（级联清理由服务层编排）。 */
    void delete(String workspaceId, String conversationId);
}
