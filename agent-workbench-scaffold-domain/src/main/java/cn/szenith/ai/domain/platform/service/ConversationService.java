package cn.szenith.ai.domain.platform.service;

import cn.szenith.ai.domain.platform.model.Conversation;
import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.model.Run;
import cn.szenith.ai.domain.platform.model.Turn;
import cn.szenith.ai.domain.platform.model.TurnAttachment;
import cn.szenith.ai.domain.platform.repository.ConversationRepository;
import cn.szenith.ai.domain.platform.repository.EventStore;
import cn.szenith.ai.domain.platform.repository.RunRepository;
import cn.szenith.ai.domain.platform.repository.TurnRepository;
import cn.szenith.ai.domain.platform.tenant.TenantContext;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.List;
import java.util.UUID;

/**
 * 会话 / 轮次 / 运行的状态机入口。
 */
public class ConversationService {

    private final ConversationRepository conversationRepository;
    private final TurnRepository turnRepository;
    private final RunRepository runRepository;
    /** 可为 null（老装配路径）：非 null 时删除会话会级联清理事件日志 */
    private final EventStore eventStore;

    public ConversationService(ConversationRepository conversationRepository,
                               TurnRepository turnRepository,
                               RunRepository runRepository) {
        this(conversationRepository, turnRepository, runRepository, null);
    }

    public ConversationService(ConversationRepository conversationRepository,
                               TurnRepository turnRepository,
                               RunRepository runRepository,
                               EventStore eventStore) {
        this.conversationRepository = conversationRepository;
        this.turnRepository = turnRepository;
        this.runRepository = runRepository;
        this.eventStore = eventStore;
    }

    public Conversation create(String workspaceId, String agentId, String title) {
        TenantContext.verify(workspaceId);
        long now = System.currentTimeMillis();
        Conversation conversation = Conversation.builder()
                .id(UUID.randomUUID().toString())
                .workspaceId(workspaceId)
                .agentId(agentId)
                .title(title == null || title.isBlank() ? "New conversation" : title)
                .status(KernelStatus.ACTIVE)
                .lastTurnAt(0L)
                .createdAt(now)
                .build();
        conversationRepository.insert(conversation);
        return conversation;
    }

    public Conversation get(String workspaceId, String conversationId) {
        TenantContext.verify(workspaceId);
        return conversationRepository.findById(workspaceId, conversationId);
    }

    public List<Conversation> list(String workspaceId, long cursor, int limit) {
        TenantContext.verify(workspaceId);
        return conversationRepository.listByWorkspace(workspaceId, cursor, limit);
    }

    /**
     * 追加一个 turn 并创建对应 run。整体在一个事务内完成 seq 分配与写入。
     */
    public TurnCreated appendTurn(String workspaceId, String conversationId, String userInput) {
        return appendTurn(workspaceId, conversationId, userInput, "fake");
    }

    public TurnCreated appendTurn(String workspaceId, String conversationId, String userInput, String runtime) {
        return appendTurn(workspaceId, conversationId, userInput, runtime, null);
    }

    public TurnCreated appendTurn(String workspaceId, String conversationId, String userInput, String runtime,
                                  List<TurnAttachment> attachments) {
        TenantContext.verify(workspaceId);
        Conversation conversation = conversationRepository.findByIdForUpdate(workspaceId, conversationId);
        if (conversation == null) {
            return null;
        }
        if (!conversation.isActive()) {
            throw new IllegalStateException("会话已关闭");
        }

        long now = System.currentTimeMillis();
        int seq = turnRepository.nextSeq(workspaceId, conversationId);
        Turn turn = Turn.builder()
                .id(UUID.randomUUID().toString())
                .conversationId(conversationId)
                .workspaceId(workspaceId)
                .seq(seq)
                .userInput(userInput)
                .attachments(attachments)
                .status(KernelStatus.RUNNING)
                .startedAt(now)
                .endedAt(0L)
                .build();
        turnRepository.insert(turn);

        Run run = Run.builder()
                .id(UUID.randomUUID().toString())
                .turnId(turn.getId())
                .workspaceId(workspaceId)
                .runtime(runtime == null || runtime.isBlank() ? "fake" : runtime)
                .status(KernelStatus.RUNNING)
                .lastSeq(0L)
                .startedAt(now)
                .endedAt(0L)
                .build();
        runRepository.insert(run);
        conversationRepository.touch(workspaceId, conversationId, now);

        return new TurnCreated(turn, run);
    }

    public List<Turn> listTurns(String workspaceId, String conversationId, int cursor, int limit) {
        TenantContext.verify(workspaceId);
        return turnRepository.listByConversation(workspaceId, conversationId, cursor, limit);
    }

    /**
     * 删除会话及其轮次 / 运行 / 事件日志。
     *
     * <p>产物（artifact）由调用方按需清理；这里只处理会话自身的关联数据，
     * 保证「会话删掉后，内核列表与历史记录不会继续残留」。</p>
     *
     * @return 是否删除了会话
     */
    public boolean delete(String workspaceId, String conversationId) {
        TenantContext.verify(workspaceId);
        if (conversationId == null || conversationId.isBlank()) {
            return false;
        }
        Conversation conversation = conversationRepository.findById(workspaceId, conversationId);
        if (conversation == null) {
            return false;
        }
        List<String> runIds = runRepository.listIdsByConversation(workspaceId, conversationId);
        if (eventStore != null && !runIds.isEmpty()) {
            eventStore.deleteByRunIds(workspaceId, runIds);
        }
        runRepository.deleteByConversation(workspaceId, conversationId);
        turnRepository.deleteByConversation(workspaceId, conversationId);
        conversationRepository.delete(workspaceId, conversationId);
        return true;
    }

    @Data
    @AllArgsConstructor
    public static class TurnCreated {
        private Turn turn;
        private Run run;
    }
}
