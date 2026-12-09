package cn.szenith.ai.domain.agent.service.chat;

import cn.szenith.ai.domain.agent.model.entity.ChatCommandEntity;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentConfigTableVO;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentRegisterVO;
import cn.szenith.ai.domain.agent.model.valobj.properties.AiAgentAutoConfigProperties;
import cn.szenith.ai.domain.agent.service.IChatService;
import cn.szenith.ai.domain.agent.service.armory.factory.DefaultArmoryFactory;
import cn.szenith.ai.types.enums.ResponseCode;
import cn.szenith.ai.types.exception.AppException;
import com.google.adk.agents.RunConfig;
import com.google.adk.events.Event;
import com.google.adk.runner.Runner;
import com.google.adk.sessions.Session;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import io.reactivex.rxjava3.core.Flowable;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class ChatService implements IChatService {

    @Resource
    private DefaultArmoryFactory defaultArmoryFactory;

    @Resource
    private AiAgentAutoConfigProperties aiAgentAutoConfigProperties;

    private final Map<String, String> userSessions = new ConcurrentHashMap<>();

    @Override
    public List<AiAgentConfigTableVO.Agent> queryAiAgentConfigList() {
        Map<String, AiAgentConfigTableVO> tables = aiAgentAutoConfigProperties.getTables();

        List<AiAgentConfigTableVO.Agent> agentList = new ArrayList<>();
        if (null != tables) {
            for (AiAgentConfigTableVO vo : tables.values()) {
                if (null != vo.getAgent()) {
                    agentList.add(vo.getAgent());
                }
            }
        }

        return agentList;
    }

    @Override
    public String createSession(String agentId, String userId) {
        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(agentId);

        if (null == aiAgentRegisterVO) {
            throw new AppException(ResponseCode.E0001.getCode());
        }

        String appName = aiAgentRegisterVO.getAppName();
        Runner runner = aiAgentRegisterVO.getRunner();

        Session session = runner.sessionService().createSession(appName, userId)
                .blockingGet();
        
        String sessionId = session.id();
        // Update cache so subsequent handleMessage calls without sessionId can use this new session
        String cacheKey = userId + "_" + agentId;
        userSessions.put(cacheKey, sessionId);
        
        return sessionId;
    }

    @Override
    public boolean hasSession(String agentId, String userId, String sessionId) {
        if (org.apache.commons.lang3.StringUtils.isBlank(sessionId)) {
            return false;
        }

        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(agentId);
        if (null == aiAgentRegisterVO) {
            return false;
        }

        try {
            return aiAgentRegisterVO.getRunner().sessionService()
                    .getSession(aiAgentRegisterVO.getAppName(), userId, sessionId, java.util.Optional.empty())
                    .blockingGet() != null;
        } catch (Exception e) {
            log.warn("会话校验失败 agentId:{} userId:{} sessionId:{}", agentId, userId, sessionId, e);
            return false;
        }
    }

    @Override
    public String ensureSession(String agentId, String userId, String sessionId) {
        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(agentId);
        if (null == aiAgentRegisterVO) {
            throw new AppException(ResponseCode.E0001.getCode());
        }
        String appName = aiAgentRegisterVO.getAppName();
        Runner runner = aiAgentRegisterVO.getRunner();
        Session session = runner.sessionService()
                .getSession(appName, userId, sessionId, java.util.Optional.empty())
                .blockingGet();
        if (session == null) {
            runner.sessionService()
                    .createSession(appName, userId, new ConcurrentHashMap<>(), sessionId)
                    .blockingGet();
        }
        return sessionId;
    }

    @Override
    public void setSessionConfig(String agentId, String userId, String sessionId, CustomApiConfig config) {
        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(agentId);
        if (aiAgentRegisterVO == null || config == null) {
            return;
        }
        try {
            Session session = aiAgentRegisterVO.getRunner().sessionService()
                    .getSession(aiAgentRegisterVO.getAppName(), userId, sessionId, java.util.Optional.empty())
                    .blockingGet();
            if (session != null) {
                session.state().put(CustomApiConfig.STATE_KEY, config.toMap());
            }
        } catch (Exception e) {
            log.warn("写入会话自定义模型配置失败 agentId:{} userId:{} sessionId:{}", agentId, userId, sessionId, e);
        }
    }

    @Override
    public List<String> handleMessage(String agentId, String userId, String message) {

        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(agentId);

        if (null == aiAgentRegisterVO) {
            throw new AppException(ResponseCode.E0001.getCode());
        }

        String cacheKey = userId + "_" + agentId;
        String sessionId = userSessions.get(cacheKey);
        if (sessionId == null) {
            sessionId = createSession(agentId, userId);
        }

        return handleMessage(agentId, userId, sessionId, message);
    }

    @Override
    public List<String> handleMessage(String agentId, String userId, String sessionId, String message) {

        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(agentId);

        if (null == aiAgentRegisterVO) {
            throw new AppException(ResponseCode.E0001.getCode());
        }

        Runner runner = aiAgentRegisterVO.getRunner();

        Content userMsg = Content.fromParts(Part.fromText(message));
        Flowable<Event> events = runner.runAsync(userId, sessionId, userMsg);

        List<String> outputs = new ArrayList<>();
        events.blockingForEach(event -> outputs.add(event.stringifyContent()));

        return outputs;
    }

    @Override
    public Flowable<Event> handleMessageStream(String agentId, String userId, String sessionId, String message) {
        return handleMessageStream(agentId, userId, sessionId, message, null);
    }

    @Override
    public Flowable<Event> handleMessageStream(String agentId, String userId, String sessionId, String message,
                                               List<ChatCommandEntity.Content.InlineData> attachments) {
        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(agentId);

        if (null == aiAgentRegisterVO) {
            throw new AppException(ResponseCode.E0001.getCode());
        }

        Runner runner = aiAgentRegisterVO.getRunner();

        Content userMsg = buildUserContent(message, attachments);
        // Enable SSE streaming mode so LLM produces partial events (per-token)
        RunConfig runConfig = RunConfig.builder().setStreamingMode(RunConfig.StreamingMode.SSE).build();
        return runner.runAsync(userId, sessionId, userMsg, runConfig);
    }

    /**
     * 组装用户消息：文本在前、附件在后（与 Gemini 约定一致）。
     * 没有附件时退化为纯文本，保证旧链路行为不变。
     */
    private Content buildUserContent(String message, List<ChatCommandEntity.Content.InlineData> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return Content.fromParts(Part.fromText(message));
        }
        List<Part> parts = new ArrayList<>();
        if (message != null && !message.isBlank()) {
            parts.add(Part.fromText(message));
        }
        for (ChatCommandEntity.Content.InlineData attachment : attachments) {
            if (attachment == null || attachment.getBytes() == null || attachment.getBytes().length == 0) {
                continue;
            }
            String mimeType = attachment.getMimeType() == null || attachment.getMimeType().isBlank()
                    ? "application/octet-stream" : attachment.getMimeType();
            // 文本类附件（如 .txt/.md）走 inline data 会被当成二进制媒体，
            // 这里转成文本 part，让模型直接读到内容。
            if (mimeType.startsWith("text/")) {
                parts.add(Part.fromText(new String(attachment.getBytes(), java.nio.charset.StandardCharsets.UTF_8)));
                continue;
            }
            parts.add(Part.fromBytes(attachment.getBytes(), mimeType));
        }
        // 只有文本、没有可发送的媒体时，退化为纯文本（避免空 parts 被上游拒绝）
        if (parts.size() == 1 && parts.get(0).text().isPresent()) {
            return Content.fromParts(parts.get(0));
        }
        if (parts.isEmpty()) {
            return Content.fromParts(Part.fromText(message == null ? "" : message));
        }
        return Content.builder().role("user").parts(parts).build();
    }

    @Override
    public List<String> handleMessage(ChatCommandEntity chatCommandEntity) {
        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(chatCommandEntity.getAgentId());

        if (null == aiAgentRegisterVO) {
            throw new AppException(ResponseCode.E0001.getCode());
        }

        List<Part> parts = new ArrayList<>();

        List<ChatCommandEntity.Content.Text> texts = chatCommandEntity.getTexts();
        if (null != texts && !texts.isEmpty()) {
            for (ChatCommandEntity.Content.Text text : texts) {
                parts.add(Part.fromText(text.getMessage()));
            }
        }

        List<ChatCommandEntity.Content.File> files = chatCommandEntity.getFiles();
        if (null != files && !files.isEmpty()) {
            for (ChatCommandEntity.Content.File file : files) {
                parts.add(Part.fromUri(file.getFileUri(), file.getMimeType()));
            }
        }

        List<ChatCommandEntity.Content.InlineData> inlineDatas = chatCommandEntity.getInlineDatas();
        if (null != inlineDatas && !inlineDatas.isEmpty()) {
            for (ChatCommandEntity.Content.InlineData inlineData : inlineDatas) {
                parts.add(Part.fromBytes(inlineData.getBytes(), inlineData.getMimeType()));
            }
        }

        Content content = Content.builder().role("user").parts(parts).build();

        // 获取运行体
        Runner runner = aiAgentRegisterVO.getRunner();

        Flowable<Event> events = runner.runAsync(chatCommandEntity.getUserId(), chatCommandEntity.getSessionId(), content);

        List<String> outputs = new ArrayList<>();
        events.blockingForEach(event -> outputs.add(event.stringifyContent()));

        return outputs;
    }

}
