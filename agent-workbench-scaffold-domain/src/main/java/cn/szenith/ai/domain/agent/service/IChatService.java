package cn.szenith.ai.domain.agent.service;

import cn.szenith.ai.domain.agent.model.entity.ChatCommandEntity;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentConfigTableVO;
import cn.szenith.ai.domain.agent.service.chat.CustomApiConfig;
import com.google.adk.events.Event;
import io.reactivex.rxjava3.core.Flowable;

import java.util.List;

/**
 * 对话接口
 *
 * @author xiaofuge bugstack.cn @小傅哥
 * 2025/12/17 08:13
 */
public interface IChatService {

    List<AiAgentConfigTableVO.Agent> queryAiAgentConfigList();

    String createSession(String agentId, String userId);

    /**
     * 判断会话在后端是否仍然存在（进程重启、脏 id 时为 false）
     */
    boolean hasSession(String agentId, String userId, String sessionId);

    /**
     * 把本轮自定义模型配置写入 ADK session state，供模型调用前读取。
     */
    void setSessionConfig(String agentId, String userId, String sessionId, CustomApiConfig config);

    /**
     * 确保指定 id 的 ADK 会话存在；不存在时按该 id 创建。
     *
     * <p>内核用 conversationId 作为 ADK sessionId，从而让同一会话的多轮请求共享上下文。</p>
     */
    String ensureSession(String agentId, String userId, String sessionId);

    List<String> handleMessage(String agentId, String userId, String message);

    List<String> handleMessage(String agentId, String userId, String sessionId, String message);

    Flowable<Event> handleMessageStream(String agentId, String userId, String sessionId, String message);

    /**
     * 带多模态附件的流式对话。附件（图片等）与文本作为同一条用户消息发送。
     */
    Flowable<Event> handleMessageStream(String agentId, String userId, String sessionId, String message,
                                        List<ChatCommandEntity.Content.InlineData> attachments);

    List<String> handleMessage(ChatCommandEntity chatCommandEntity);

}
