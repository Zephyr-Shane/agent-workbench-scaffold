package cn.szenith.ai.trigger.http;

import cn.szenith.ai.api.IAgentService;
import cn.szenith.ai.api.dto.*;
import cn.szenith.ai.api.response.Response;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentConfigTableVO;
import cn.szenith.ai.domain.agent.service.IChatService;
import cn.szenith.ai.types.enums.ResponseCode;
import cn.szenith.ai.types.exception.AppException;
import com.alibaba.fastjson.JSON;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import javax.annotation.Resource;
import java.util.List;
import java.util.stream.Collectors;

import cn.szenith.ai.domain.agent.service.chat.CustomApiConfig;
import cn.szenith.ai.trigger.security.AuthContext;
import org.apache.commons.lang3.StringUtils;

/**
 *
 * @author xiaofuge bugstack.cn @小傅哥
 * 2026/1/20 08:23
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/")
public class AgentServiceController implements IAgentService {

    @Resource
    private IChatService chatService;
    @Resource
    private cn.szenith.ai.infrastructure.dao.IPlatformAssetDao platformAssetDao;

    @RequestMapping(value = "query_ai_agent_config_list", method = RequestMethod.GET)
    @Override
    public Response<List<AiAgentConfigResponseDTO>> queryAiAgentConfigList() {
        try {
            log.info("查询智能体配置列表");

            List<AiAgentConfigTableVO.Agent> agentConfigs = chatService.queryAiAgentConfigList();

            List<AiAgentConfigResponseDTO> responseDTOS = agentConfigs.stream().map(agentConfig -> {
                AiAgentConfigResponseDTO responseDTO = new AiAgentConfigResponseDTO();
                responseDTO.setAgentId(agentConfig.getAgentId());
                responseDTO.setAgentName(agentConfig.getAgentName());
                responseDTO.setAgentDesc(agentConfig.getAgentDesc());
                return responseDTO;
            }).collect(Collectors.toList());

            return Response.<List<AiAgentConfigResponseDTO>>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(responseDTOS)
                    .build();

        } catch (AppException e) {
            log.error("查询智能体配置列表异常", e);
            return Response.<List<AiAgentConfigResponseDTO>>builder()
                    .code(e.getCode())
                    .info(e.getInfo())
                    .build();
        } catch (Exception e) {
            log.error("查询智能体配置列表失败", e);
            return Response.<List<AiAgentConfigResponseDTO>>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @RequestMapping(value = "create_session", method = RequestMethod.POST)
    @Override
    public Response<CreateSessionResponseDTO> createSession(@RequestBody CreateSessionRequestDTO requestDTO) {
        try {
            // 身份只来自 token，忽略请求体中的 userId
            requestDTO.setUserId(AuthContext.userId());
            log.info("创建会话 agentId:{} userId:{}", requestDTO.getAgentId(), requestDTO.getUserId());
            String sessionId = chatService.createSession(requestDTO.getAgentId(), requestDTO.getUserId());

            CreateSessionResponseDTO responseDTO = new CreateSessionResponseDTO();
            responseDTO.setSessionId(sessionId);

            return Response.<CreateSessionResponseDTO>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(responseDTO)
                    .build();
        } catch (AppException e) {
            log.error("查询智能体配置列表异常", e);
            return Response.<CreateSessionResponseDTO>builder()
                    .code(e.getCode())
                    .info(e.getInfo())
                    .build();
        } catch (Exception e) {
            log.error("创建会话失败 agentId:{} userId:{}", requestDTO.getAgentId(), requestDTO.getUserId(), e);
            return Response.<CreateSessionResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @RequestMapping(value = "create_session", method = RequestMethod.GET)
    public Response<CreateSessionResponseDTO> createSession(@RequestParam("agentId") String agentId) {
        CreateSessionRequestDTO requestDTO = new CreateSessionRequestDTO();
        requestDTO.setAgentId(agentId);
        return createSession(requestDTO);
    }

    @RequestMapping(value = "chat", method = RequestMethod.POST)
    @Override
    public Response<ChatResponseDTO> chat(@RequestBody ChatRequestDTO requestDTO) {
        try {
            requestDTO.setUserId(AuthContext.userId());
            log.info("智能体对话 agentId:{} userId:{}", requestDTO.getAgentId(), requestDTO.getUserId());
            String sessionId = requestDTO.getSessionId();
            if (sessionId == null || sessionId.isEmpty()) {
                sessionId = chatService.createSession(requestDTO.getAgentId(), requestDTO.getUserId());
            }

            // 保存用户自定义配置：写入 ADK session state，不再使用静态 Map
            CustomApiConfig config = CustomApiConfig.builder()
                    .baseUrl(requestDTO.getCustomBaseUrl())
                    .apiKey(requestDTO.getCustomApiKey())
                    .completionsPath(requestDTO.getCustomCompletionsPath())
                    .model(requestDTO.getCustomModel())
                    .customModelSelected(StringUtils.isNotBlank(requestDTO.getCustomModel()))
                    .build();
            chatService.setSessionConfig(requestDTO.getAgentId(), requestDTO.getUserId(), sessionId, config);

            List<String> messages = chatService.handleMessage(requestDTO.getAgentId(), requestDTO.getUserId(), sessionId, requestDTO.getMessage());

            ChatResponseDTO responseDTO = new ChatResponseDTO();
            try {
                // 尝试获取最后一条消息并解析
                String result = messages.stream().reduce((first, second) -> second).orElse("");
                ChatResponseDTO parsed = JSON.parseObject(result, ChatResponseDTO.class);
                if (null != parsed) {
                    responseDTO = parsed;
                    // 如果解析后的对象 type 为空，则默认为 user
                    if (null == responseDTO.getType()) {
                        responseDTO.setType("user");
                    }
                } else {
                    responseDTO.setType("user");
                    responseDTO.setContent(String.join("\n", messages));
                }
            } catch (Exception e) {
                responseDTO.setType("user");
                responseDTO.setContent(String.join("\n", messages));
            }

            return Response.<ChatResponseDTO>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(responseDTO)
                    .build();
        } catch (AppException e) {
            log.error("智能体对话异常", e);
            return Response.<ChatResponseDTO>builder()
                    .code(e.getCode())
                    .info(e.getInfo())
                    .build();
        } catch (Exception e) {
            log.error("智能体对话败 agentId:{} userId:{}", requestDTO.getAgentId(), requestDTO.getUserId(), e);
            return Response.<ChatResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @RequestMapping(value = "chat_stream", method = RequestMethod.POST)
    @Override
    public ResponseBodyEmitter chatStream(@RequestBody ChatRequestDTO requestDTO) {
        ResponseBodyEmitter emitter = new ResponseBodyEmitter(5 * 60 * 1000L) {
            @Override
            protected void extendResponse(org.springframework.http.server.ServerHttpResponse outputMessage) {
                outputMessage.getHeaders().set("Content-Type", "application/x-ndjson");
            }
        };
        try {
            // 身份只来自 token，忽略请求体中的 userId
            requestDTO.setUserId(AuthContext.userId());
            log.info("流式对话 agentId:{} userId:{} sessionId:{} message:{}", requestDTO.getAgentId(), requestDTO.getUserId(), requestDTO.getSessionId(), requestDTO.getMessage());

            // Ensure session exists：会话缺失（进程重启 / 前端缓存了脏 id）时直接重建，
            // 避免 Runner 抛 Session not found 导致响应流被中断
            String sessionId = requestDTO.getSessionId();
            if (!chatService.hasSession(requestDTO.getAgentId(), requestDTO.getUserId(), sessionId)) {
                sessionId = chatService.createSession(requestDTO.getAgentId(), requestDTO.getUserId());
                log.warn("后端会话不存在，已自动重建 agentId:{} userId:{} 旧 sessionId:{} 新 sessionId:{}",
                        requestDTO.getAgentId(), requestDTO.getUserId(), requestDTO.getSessionId(), sessionId);
            }

            final String finalSessionId = sessionId;
            // 会话可能被重建：把权威 sessionId 回传前端，避免后续请求继续携带失效 id
            try {
                com.alibaba.fastjson.JSONObject sessionMsg = new com.alibaba.fastjson.JSONObject();
                sessionMsg.put("phase", "session");
                com.alibaba.fastjson.JSONObject sessionChunk = new com.alibaba.fastjson.JSONObject();
                sessionChunk.put("type", "session");
                sessionChunk.put("content", finalSessionId);
                sessionMsg.put("chunk", sessionChunk);
                emitter.send(sessionMsg.toJSONString() + "\n");
            } catch (Exception ignored) {
            }

            // 前端会话 key（可选）：服务端在生成完成时权威落库资产快照（不依赖前端在线）
            final String assetSessionKey = requestDTO.getSessionKey();
            final java.util.concurrent.atomic.AtomicReference<String> finalDrawioXml = new java.util.concurrent.atomic.AtomicReference<>(null);
            final java.util.concurrent.atomic.AtomicReference<String> finalDrawioSummary = new java.util.concurrent.atomic.AtomicReference<>(null);
            // 本轮快照落库后的 id：随 done 回传，前端消息只存这个引用（避免前端二次落库产生重复记录）
            final java.util.concurrent.atomic.AtomicReference<Long> finalAssetId = new java.util.concurrent.atomic.AtomicReference<>(null);
            // 每个 agent 的完整输出：done 时从后往前（reviewer → drawer → analyst）找
            // 「给用户的回答」（chat / user JSON）补发给前端。
            // 不能只收集 analyst：模型不一定遵守输出契约，知识问答时 analyst 可能直接输出
            // 纯文本，而把 chat JSON 交给 reviewer（实测 2026-12-07 Spring Cloud 一问）。
            // 收集上限只做内存保护（防超长输出撑爆内存），绝不能用这个上限去截断要补发的正文。
            final java.util.concurrent.ConcurrentHashMap<String, StringBuilder> textByAuthor = new java.util.concurrent.ConcurrentHashMap<>();
            final java.util.List<String> authorOrder = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
            final int DESIGN_NOTES_COLLECT_LIMIT = 64_000;
            // 补发给前端的正文上限：超长回答按段落边界裁剪，保证「有回答」而不是「没有回答」
            final int DESIGN_NOTES_SEND_MAX = 4_000;

            // 保存用户自定义配置：写入 ADK session state，不再使用静态 Map
            CustomApiConfig config = CustomApiConfig.builder()
                    .baseUrl(requestDTO.getCustomBaseUrl())
                    .apiKey(requestDTO.getCustomApiKey())
                    .completionsPath(requestDTO.getCustomCompletionsPath())
                    .model(requestDTO.getCustomModel())
                    .customModelSelected(StringUtils.isNotBlank(requestDTO.getCustomModel()))
                    .build();
            chatService.setSessionConfig(requestDTO.getAgentId(), requestDTO.getUserId(), finalSessionId, config);

            // Accumulate partial text per author, detect complete JSON lines to flush incrementally
            final java.util.concurrent.ConcurrentHashMap<String, StringBuilder> authorBuffers = new java.util.concurrent.ConcurrentHashMap<>();
            // 每个 author 本轮是否已经通过 partial 分片累积过文本。ADK 的流式适配器在最后会补发
            // 一个携带完整文本的聚合事件（partial=false，用于落库与 outputKey）；前端只需要分片
            // 的实时效果，聚合事件不能再把同一段文字追加一遍，否则正文会重复。
            final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicBoolean> sawPartialByAuthor = new java.util.concurrent.ConcurrentHashMap<>();
            // 语义图协议（node / edge / done）的行缓冲：旧链路也要能把语义 JSON 转成 XML，
            // 否则前端收不到任何节点，会误判「未收到有效响应」并丢弃会话记忆。
            // 按 phase 分开累积：drawer 出初稿（drawing）、reviewer 出修正稿（reviewing），
            // 结束时优先用修正稿，避免两份节点拼在一起重复。
            final java.util.concurrent.ConcurrentHashMap<String, StringBuilder> semanticBuffers = new java.util.concurrent.ConcurrentHashMap<>();
            final java.util.List<String> semanticPhaseOrder = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

            io.reactivex.rxjava3.disposables.Disposable disposable = chatService.handleMessageStream(requestDTO.getAgentId(), requestDTO.getUserId(), finalSessionId, requestDTO.getMessage(), toInlineData(requestDTO.getAttachments()))
                    .subscribe(
                            event -> {
                                try {
                                    // Determine phase from author
                                    String author = event.author();
                                    String phase;
                                    switch (author != null ? author : "unknown") {
                                        case "agent_analyst":
                                        case "agent_ppt_analyst":
                                            phase = "analyzing";
                                            break;
                                        // 入口/分诊智能体：知识问答由它直接产出纯文本。
                                        // 不流式下发 token（见下方 isAnalyst），在 done 时
                                        // 作为 user 正文统一补发，避免同时出现在「步骤」和「正文」两处。
                                        case "agent_router":
                                            phase = "answering";
                                            break;
                                        case "agent_drawer":
                                            phase = "drawing";
                                            break;
                                        case "agent_ppt_generator":
                                            phase = "generating";
                                            break;
                                        case "agent_reviewer":
                                        case "agent_ppt_reviewer":
                                            phase = "reviewing";
                                            break;
                                        default:
                                            phase = "thinking";
                                    }

                                    // 把 ADK 事件里的真实 usage 透传给前端：上下文占比要用
                                    // 「单次调用真正塞进去的 prompt tokens」，而不是按字符数估算。
                                    // 多 agent 串行时每轮会有多次 usage，前端取本轮最大值即上下文占用。
                                    event.usageMetadata().ifPresent(usage -> {
                                        com.alibaba.fastjson.JSONObject usageMsg = new com.alibaba.fastjson.JSONObject();
                                        usageMsg.put("phase", "usage");
                                        com.alibaba.fastjson.JSONObject usageChunk = new com.alibaba.fastjson.JSONObject();
                                        usageChunk.put("type", "usage");
                                        usage.promptTokenCount().ifPresent(v -> usageChunk.put("promptTokens", v));
                                        usage.candidatesTokenCount().ifPresent(v -> usageChunk.put("candidatesTokens", v));
                                        usage.totalTokenCount().ifPresent(v -> usageChunk.put("totalTokens", v));
                                        usageChunk.put("author", author);
                                        usageMsg.put("chunk", usageChunk);
                                        try {
                                            emitter.send(usageMsg.toJSONString() + "\n");
                                        } catch (Exception ignored) {}
                                    });

                                    // Skip events that are purely function calls/responses (tool invocations)
                                    if (!event.functionCalls().isEmpty() || !event.functionResponses().isEmpty()) {
                                        return;
                                    }

                                    String content = event.stringifyContent();
                                    if (content == null || content.isEmpty()) {
                                        return;
                                    }

                                    boolean isPartial = event.partial().orElse(false);
                                    java.util.concurrent.atomic.AtomicBoolean sawPartial =
                                            sawPartialByAuthor.computeIfAbsent(
                                                    author, k -> new java.util.concurrent.atomic.AtomicBoolean(false));
                                    // 聚合事件（partial=false）在已经收到过流式分片时，其 content 是
                                    // 前面所有分片的拼接，重复处理会导致正文重复、语义节点重复。
                                    boolean aggregateDuplicate = !isPartial && sawPartial.getAndSet(false);
                                    if (isPartial) {
                                        sawPartial.set(true);
                                    }

                                    // 收集每个 agent 的完整输出（done 时统一找 chat JSON 补发）
                                    if (!aggregateDuplicate && textByAuthor.computeIfAbsent(author, k -> {
                                        authorOrder.add(k);
                                        return new StringBuilder();
                                    }).length() < DESIGN_NOTES_COLLECT_LIMIT) {
                                        textByAuthor.get(author).append(content);
                                    }

                                    // For PPT generation and reviewing, stream the content directly as ppt_raw
                                    // This prevents buffering huge JSON strings and causing frontend timeouts
                                    if (!aggregateDuplicate
                                            && ("agent_ppt_generator".equals(author) || "agent_ppt_reviewer".equals(author))) {
                                        try {
                                            com.alibaba.fastjson.JSONObject wrapper = new com.alibaba.fastjson.JSONObject();
                                            wrapper.put("phase", phase);
                                            com.alibaba.fastjson.JSONObject chunk = new com.alibaba.fastjson.JSONObject();
                                            chunk.put("type", "ppt_raw");
                                            chunk.put("raw", content);
                                            wrapper.put("chunk", chunk);
                                            emitter.send(wrapper.toJSONString() + "\n");
                                        } catch (Exception ignored) {}
                                        return;
                                    }

                                    // 聚合事件与已收分片重复：实时文本、语义行都已在分片阶段处理过，
                                    // 这里只把状态清理掉，不再向前端重复推送。
                                    if (aggregateDuplicate) {
                                        return;
                                    }

                                    StringBuilder buffer = authorBuffers.computeIfAbsent(author, k -> new StringBuilder());
                                    
                                    String currentActiveLine;
                                    int lastNewline = buffer.lastIndexOf("\n");
                                    if (lastNewline >= 0) {
                                        currentActiveLine = buffer.substring(lastNewline + 1);
                                    } else {
                                        currentActiveLine = buffer.toString();
                                    }
                                    currentActiveLine = currentActiveLine.trim();
                                    
                                    boolean isLikelyJson = currentActiveLine.startsWith("{") || (currentActiveLine.isEmpty() && content.trim().startsWith("{"));

                                    // 分析师的输出：绘图意图下是内部绘图需求分析，不应作为对话正文流出；
                                    // 只有知识问答 / 追问（chat/user JSON）才在 done 时统一补发。
                                    // 入口/分诊智能体同理：它的纯文本是「给用户的回答」，在 done 时
                                    // 作为 user 正文补发；若实时当 token 流出，会同时出现在步骤区。
                                    boolean isAnalyst = "agent_analyst".equals(author)
                                            || "agent_ppt_analyst".equals(author)
                                            || "agent_router".equals(author);

                                    if (!isLikelyJson && !isAnalyst) {
                                        // 向前端发送实时的 token 数据，仅对非JSON数据发送，避免前端出现乱码
                                        try {
                                            com.alibaba.fastjson.JSONObject tokenMsg = new com.alibaba.fastjson.JSONObject();
                                            tokenMsg.put("phase", phase);
                                            com.alibaba.fastjson.JSONObject tokenChunk = new com.alibaba.fastjson.JSONObject();
                                            tokenChunk.put("type", "token");
                                            tokenChunk.put("content", content);
                                            tokenMsg.put("chunk", tokenChunk);
                                            emitter.send(tokenMsg.toJSONString() + "\n");
                                        } catch (Exception ignored) {}
                                    }

                                    buffer.append(content);

                                    // Check if the buffer contains complete JSON lines we can flush
                                    String accumulated = buffer.toString();

                                    // Process complete lines when:
                                    // 1. NOT a partial event (final event), OR
                                    // 2. Buffer contains a newline (at least one complete line)
                                    if (!isPartial || accumulated.contains("\n")) {
                                        String[] lines = accumulated.split("\n", -1);
                                        String remaining = lines[lines.length - 1];

                                        // Reset buffer
                                        buffer.setLength(0);
                                        if (!remaining.isEmpty()) {
                                            buffer.append(remaining);
                                        }

                                        // Process complete lines
                                        int processUpTo = isPartial ? lines.length - 1 : lines.length;
                                        for (int i = 0; i < processUpTo; i++) {
                                            String line = lines[i].trim();
                                            if (line.isEmpty()) continue;
                                            processAndSendLine(emitter, phase, line, finalDrawioXml, finalDrawioSummary, semanticBuffers, semanticPhaseOrder);
                                        }
                                    }

                                    // If this is a non-partial event (final), flush any remaining buffer
                                    if (!isPartial) {
                                        String remaining = buffer.toString().trim();
                                        buffer.setLength(0);
                                        if (!remaining.isEmpty()) {
                                            processAndSendLine(emitter, phase, remaining, finalDrawioXml, finalDrawioSummary, semanticBuffers, semanticPhaseOrder);
                                        }
                                    }
                                } catch (Exception e) {
                                    throw new RuntimeException(e);
                                }
                            },
                            error -> {
                                if (error instanceof IllegalStateException && error.getMessage() != null && error.getMessage().contains("ResponseBodyEmitter has already completed")) {
                                    log.warn("流式对话已结束(客户端断开或主动完成)");
                                    return;
                                }
                                if (error instanceof java.io.IOException || (error.getMessage() != null && error.getMessage().contains("Broken pipe"))) {
                                    log.warn("流式对话连接断开: {}", error.getMessage());
                                    return;
                                }
                                // If the cause is one of the above
                                if (error.getCause() instanceof IllegalStateException && error.getCause().getMessage() != null && error.getCause().getMessage().contains("ResponseBodyEmitter has already completed")) {
                                    log.warn("流式对话已结束(客户端断开或主动完成)");
                                    return;
                                }
                                if (error.getCause() instanceof java.io.IOException) {
                                    log.warn("流式对话连接断开: {}", error.getCause().getMessage());
                                    return;
                                }
                                log.error("流式对话异常", error);
                                try {
                                    com.alibaba.fastjson.JSONObject errMsg = new com.alibaba.fastjson.JSONObject();
                                    errMsg.put("phase", "error");
                                    com.alibaba.fastjson.JSONObject chunk = new com.alibaba.fastjson.JSONObject();
                                    chunk.put("type", "error");
                                    // 把真实原因带给前端（对话内红色告警行），不要只说「请重试」
                                    String reason = error.getMessage();
                                    if (reason == null || reason.isBlank()) {
                                        reason = error.getClass().getSimpleName();
                                    }
                                    chunk.put("content", "对话异常：" + reason + "。会话上下文已保留，可直接重试或继续追问。");
                                    errMsg.put("chunk", chunk);
                                    emitter.send(errMsg.toJSONString() + "\n");
                                } catch (Exception ignored) {}
                                emitter.completeWithError(error);
                            },
                            () -> {
                                // Flush any remaining buffers
                                for (java.util.Map.Entry<String, StringBuilder> entry : authorBuffers.entrySet()) {
                                    // 入口/分析类 agent 的文本是「最终回答」或「内部推理」，
                                    // 会在下面作为 user 正文补发，不能在步骤区再刷一遍。
                                    if ("agent_router".equals(entry.getKey())
                                            || "agent_analyst".equals(entry.getKey())
                                            || "agent_ppt_analyst".equals(entry.getKey())) {
                                        continue;
                                    }
                                    StringBuilder buf = entry.getValue();
                                    String remaining = buf.toString().trim();
                                    if (!remaining.isEmpty()) {
                                        try {
                                            processAndSendLine(emitter, "done", remaining, finalDrawioXml, finalDrawioSummary, semanticBuffers, semanticPhaseOrder);
                                        } catch (Exception ignored) {}
                                    }
                                }
                                // 服务端权威落库资产快照（生成完成即存档，不依赖前端在线；失败仅记日志不阻断）
                                String assetXml = finalDrawioXml.get();
                                if (StringUtils.isNotBlank(assetSessionKey) && StringUtils.isNotBlank(assetXml)) {
                                    try {
                                        long count = platformAssetDao.countBySession(assetSessionKey);
                                        if (count >= 50) {
                                            platformAssetDao.deleteOldest(assetSessionKey, (int) (count - 49));
                                        }
                                        cn.szenith.ai.infrastructure.dao.po.PlatformAssetPO assetPO =
                                                cn.szenith.ai.infrastructure.dao.po.PlatformAssetPO.builder()
                                                        .sessionKey(assetSessionKey)
                                                        .userId(requestDTO.getUserId())
                                                        .agentType("drawio")
                                                        .assetType("drawio_xml")
                                                        .summary(finalDrawioSummary.get())
                                                        .content(assetXml)
                                                        .createdAt(System.currentTimeMillis())
                                                        .build();
                                        platformAssetDao.insert(assetPO);
                                        finalAssetId.set(assetPO.getId());
                                        log.info("资产快照服务端落库完成 sessionKey:{} id:{} summary:{}", assetSessionKey, assetPO.getId(), finalDrawioSummary.get());
                                    } catch (Exception e) {
                                        log.warn("资产快照服务端落库失败 sessionKey:{}", assetSessionKey, e);
                                    }
                                }

                                // 给用户的回答：从后往前（reviewer → drawer → analyst）找 chat / user JSON。
                                // reviewer 是修正稿优先级最高；analyst 是原始回答。
                                // 关键：不能只看 analyst——模型不一定遵守输出契约，实测知识问答时
                                // analyst 输出纯文本、reviewer 才包 chat JSON，只收集 analyst 会整轮丢回答。
                                try {
                                    String answer = null;
                                    java.util.List<String> orderSnapshot;
                                    synchronized (authorOrder) {
                                        orderSnapshot = new java.util.ArrayList<>(authorOrder);
                                    }
                                    for (int i = orderSnapshot.size() - 1; i >= 0 && StringUtils.isBlank(answer); i--) {
                                        StringBuilder buf = textByAuthor.get(orderSnapshot.get(i));
                                        if (buf == null) continue;
                                        answer = extractChatAnswerLenient(buf.toString().trim());
                                    }
                                    // 兜底：本轮没画图、也没有任何 agent 输出 chat JSON 时，
                                    // 把最后一个 agent 的纯文本作为回答（画图轮 finalDrawioXml 非空，不会走到这里）。
                                    if (StringUtils.isBlank(answer) && StringUtils.isBlank(finalDrawioXml.get())
                                            && !orderSnapshot.isEmpty()) {
                                        StringBuilder buf = textByAuthor.get(orderSnapshot.get(orderSnapshot.size() - 1));
                                        if (buf != null) {
                                            String plain = buf.toString().trim();
                                            // 明确是内部绘图分析 / 语义 JSON 的不补发
                                            if (StringUtils.isNotBlank(plain) && !plain.startsWith("{") && !plain.startsWith("<")) {
                                                answer = plain;
                                            }
                                        }
                                    }
                                    if (StringUtils.isNotBlank(answer)) {
                                        if (answer.length() > DESIGN_NOTES_SEND_MAX) {
                                            // 按段落边界裁剪，保住完整句子；不追加省略号以外的断句
                                            int cut = answer.lastIndexOf('\n', DESIGN_NOTES_SEND_MAX);
                                            if (cut < DESIGN_NOTES_SEND_MAX / 2) {
                                                cut = answer.lastIndexOf('。', DESIGN_NOTES_SEND_MAX);
                                            }
                                            if (cut < DESIGN_NOTES_SEND_MAX / 2) {
                                                cut = DESIGN_NOTES_SEND_MAX;
                                            }
                                            answer = answer.substring(0, cut).trim() + "\n\n（回答较长，已截断）";
                                        }
                                        com.alibaba.fastjson.JSONObject designMsg = new com.alibaba.fastjson.JSONObject();
                                        designMsg.put("phase", "done");
                                        com.alibaba.fastjson.JSONObject designChunk = new com.alibaba.fastjson.JSONObject();
                                        designChunk.put("type", "user");
                                        designChunk.put("content", answer);
                                        designMsg.put("chunk", designChunk);
                                        emitter.send(designMsg.toJSONString() + "\n");
                                    }
                                } catch (Exception e) {
                                    log.warn("补发回答失败 sessionId:{}", finalSessionId, e);
                                }

                                try {
                                    com.alibaba.fastjson.JSONObject doneMsg = new com.alibaba.fastjson.JSONObject();
                                    doneMsg.put("phase", "done");
                                    com.alibaba.fastjson.JSONObject chunk = new com.alibaba.fastjson.JSONObject();
                                    chunk.put("type", "done");
                                    chunk.put("assetId", finalAssetId.get());
                                    doneMsg.put("chunk", chunk);
                                    emitter.send(doneMsg.toJSONString() + "\n");
                                } catch (Exception ignored) {}
                                emitter.complete();
                            }
                    );

            emitter.onCompletion(() -> {
                log.info("流式对话 emitter.onCompletion sessionId:{}", finalSessionId);
                if (!disposable.isDisposed()) {
                    disposable.dispose();
                }
            });
            emitter.onTimeout(() -> {
                log.info("流式对话 emitter.onTimeout sessionId:{}", finalSessionId);
                if (!disposable.isDisposed()) {
                    disposable.dispose();
                }
            });
            emitter.onError(e -> {
                log.info("流式对话 emitter.onError sessionId:{}", finalSessionId);
                if (!disposable.isDisposed()) {
                    disposable.dispose();
                }
            });
        } catch (Exception e) {
            log.error("流式对话失败", e);
            emitter.completeWithError(e);
        }
        return emitter;
    }

    /**
     * Process a single line: try to parse as drawio/PPT JSON, otherwise send as status text.
     *
     * <p>同时支持两套绘图协议：</p>
     * <ul>
     *   <li>旧协议 {@code drawio_node/drawio_edge/drawio_done}（模型直接给 XML 片段）；</li>
     *   <li>语义协议 {@code node/edge/done}（模型只给语义，服务端校验、布局、生成 XML）。</li>
     * </ul>
     * 语义协议的行先累积到 {@code semanticLines}，遇到 {@code done} 时统一走 DrawioPipeline
     * 生成 XML，并以 {@code drawio_done} 下发，前端两条链路都能消费。
     */
    private void processAndSendLine(ResponseBodyEmitter emitter, String phase, String line,
                                    java.util.concurrent.atomic.AtomicReference<String> finalDrawioXml,
                                    java.util.concurrent.atomic.AtomicReference<String> finalDrawioSummary,
                                    java.util.concurrent.ConcurrentHashMap<String, StringBuilder> semanticBuffers,
                                    java.util.List<String> semanticPhaseOrder) throws Exception {
        try {
            com.alibaba.fastjson.JSONObject json = com.alibaba.fastjson.JSON.parseObject(line);
            if (json != null && json.containsKey("type")) {
                String type = json.getString("type");

                // ===== 语义图协议：累积 node / edge，遇到 done 时服务端生成 XML =====
                if ("node".equals(type) || "edge".equals(type)) {
                    if (!semanticPhaseOrder.contains(phase)) {
                        semanticPhaseOrder.add(phase);
                    }
                    semanticBuffers.computeIfAbsent(phase, k -> new StringBuilder())
                            .append(line).append('\n');
                    // 让前端看到绘图进度（节点/连线数量），但不把语义 JSON 当正文
                    com.alibaba.fastjson.JSONObject statusMsg = new com.alibaba.fastjson.JSONObject();
                    statusMsg.put("phase", phase);
                    com.alibaba.fastjson.JSONObject statusChunk = new com.alibaba.fastjson.JSONObject();
                    statusChunk.put("type", "status");
                    statusChunk.put("content", "node".equals(type)
                            ? "添加节点：" + json.getString("label")
                            : "连接：" + json.getString("from") + " → " + json.getString("to"));
                    statusMsg.put("chunk", statusChunk);
                    emitter.send(statusMsg.toJSONString() + "\n");
                    return;
                }
                if ("done".equals(type)) {
                    emitSemanticArtifact(emitter, phase, semanticBuffers, semanticPhaseOrder, json,
                            finalDrawioXml, finalDrawioSummary);
                    return;
                }

                if ("drawio_node".equals(type) || "drawio_edge".equals(type) || "drawio_done".equals(type) || "user".equals(type) || "drawio".equals(type)) {
                    // 记录最终图表 XML（与前端 isFinalStage 判定一致：phase 为 drawing/done 的 drawio_done 即最终稿）
                    if ("drawio_done".equals(type) && ("drawing".equals(phase) || "done".equals(phase))) {
                        String xml = json.getString("content");
                        if (StringUtils.isNotBlank(xml)) {
                            finalDrawioXml.set(xml);
                            finalDrawioSummary.set((xml.split("<mxCell ", -1).length - 1) + " 个元素");
                        }
                    }
                    // Structured drawio output - pass through with phase info
                    com.alibaba.fastjson.JSONObject wrapper = new com.alibaba.fastjson.JSONObject();
                    wrapper.put("phase", phase);
                    wrapper.put("chunk", json);
                    emitter.send(wrapper.toJSONString() + "\n");
                    
                    // 模拟人类画图操作停顿，让前端有足够的时间进行渲染
                    if ("drawio_node".equals(type) || "drawio_edge".equals(type)) {
                        Thread.sleep(250);
                    }
                    
                    return;
                }
                
                // PPT output: send entire JSON as ppt_raw for frontend incremental parsing
                if ("ppt".equals(type) || json.containsKey("slides")) {
                    com.alibaba.fastjson.JSONObject wrapper = new com.alibaba.fastjson.JSONObject();
                    wrapper.put("phase", phase);
                    com.alibaba.fastjson.JSONObject chunk = new com.alibaba.fastjson.JSONObject();
                    chunk.put("type", "ppt_raw");
                    chunk.put("raw", line);
                    wrapper.put("chunk", chunk);
                    emitter.send(wrapper.toJSONString() + "\n");
                    return;
                }
            }
        } catch (Exception parseEx) {
            // Not a JSON line, fall through to treat as text
        }

        // Check if this line looks like it might be part of a PPT JSON (contains slide-like structures)
        // Send as ppt_raw for incremental parsing on the frontend
        if (line.contains("\"slides\"") || line.contains("\"slideIndex\"") || line.contains("\"elements\"")) {
            com.alibaba.fastjson.JSONObject wrapper = new com.alibaba.fastjson.JSONObject();
            wrapper.put("phase", phase);
            com.alibaba.fastjson.JSONObject chunk = new com.alibaba.fastjson.JSONObject();
            chunk.put("type", "ppt_raw");
            chunk.put("raw", line);
            wrapper.put("chunk", chunk);
            emitter.send(wrapper.toJSONString() + "\n");
            return;
        }

        // Non-JSON content or unrecognized JSON - send as phase status
        com.alibaba.fastjson.JSONObject statusMsg = new com.alibaba.fastjson.JSONObject();
        com.alibaba.fastjson.JSONObject chunk = new com.alibaba.fastjson.JSONObject();
        chunk.put("type", "status");
        chunk.put("content", line);
        statusMsg.put("phase", phase);
        statusMsg.put("chunk", chunk);
        emitter.send(statusMsg.toJSONString() + "\n");
    }

    /**
     * 语义图结束：把累积的 node / edge 行交给 {@code DrawioPipeline} 做校验、布局、生成 XML，
     * 再以旧协议的 {@code drawio_done} 下发给前端（前端两条链路都认这个类型）。
     *
     * <p>按 phase 从新到旧尝试：reviewer 的修正稿优先，失败则退回 drawer 的初稿。
     * 全部失败才发 error chunk（前端会在对话里显示红色告警行）。</p>
     */
    private void emitSemanticArtifact(ResponseBodyEmitter emitter, String phase,
                                      java.util.concurrent.ConcurrentHashMap<String, StringBuilder> semanticBuffers,
                                      java.util.List<String> semanticPhaseOrder,
                                      com.alibaba.fastjson.JSONObject doneJson,
                                      java.util.concurrent.atomic.AtomicReference<String> finalDrawioXml,
                                      java.util.concurrent.atomic.AtomicReference<String> finalDrawioSummary) throws Exception {
        cn.szenith.ai.domain.packs.drawio.DrawioPipeline.Result result = null;
        Exception lastError = null;
        java.util.List<String> phases;
        synchronized (semanticPhaseOrder) {
            phases = new java.util.ArrayList<>(semanticPhaseOrder);
        }
        // 从后往前：reviewer 的修正稿优先级最高
        for (int i = phases.size() - 1; i >= 0; i--) {
            String key = phases.get(i);
            StringBuilder buffer = semanticBuffers.get(key);
            if (buffer == null || buffer.length() == 0) {
                continue;
            }
            String raw = buffer.toString();
            buffer.setLength(0);
            try {
                result = new cn.szenith.ai.domain.packs.drawio.DrawioPipeline().build(raw);
                break;
            } catch (Exception e) {
                lastError = e;
                log.warn("语义图生成失败 phase:{}，尝试更早的候选", key, e);
            }
        }
        // 清理所有缓冲，避免下一轮重复
        semanticBuffers.clear();
        synchronized (semanticPhaseOrder) {
            semanticPhaseOrder.clear();
        }

        if (result == null) {
            // 已经成功出过图（例如 drawer 的初稿已下发），reviewer 的 done 无新内容时不要报错
            if (StringUtils.isNotBlank(finalDrawioXml.get())) {
                log.info("语义图 reviewer 无新增内容，沿用已生成的图表 phase:{}", phase);
                return;
            }
            com.alibaba.fastjson.JSONObject errMsg = new com.alibaba.fastjson.JSONObject();
            errMsg.put("phase", "error");
            com.alibaba.fastjson.JSONObject chunk = new com.alibaba.fastjson.JSONObject();
            chunk.put("type", "error");
            chunk.put("content", "图表生成失败：" + (lastError == null || lastError.getMessage() == null
                    ? "语义数据不完整" : lastError.getMessage()));
            errMsg.put("chunk", chunk);
            emitter.send(errMsg.toJSONString() + "\n");
            return;
        }

        String xml = result.xml();
        int nodeCount = result.graph().nodeCount();
        int edgeCount = result.graph().edgeCount();
        finalDrawioXml.set(xml);
        finalDrawioSummary.set(nodeCount + " 节点 / " + edgeCount + " 连线");

        com.alibaba.fastjson.JSONObject wrapper = new com.alibaba.fastjson.JSONObject();
        wrapper.put("phase", "done");
        com.alibaba.fastjson.JSONObject chunk = new com.alibaba.fastjson.JSONObject();
        chunk.put("type", "drawio_done");
        chunk.put("content", xml);
        chunk.put("nodeCount", nodeCount);
        chunk.put("edgeCount", edgeCount);
        String title = doneJson == null ? null : doneJson.getString("title");
        if (StringUtils.isNotBlank(title)) {
            chunk.put("title", title.trim());
        }
        wrapper.put("chunk", chunk);
        emitter.send(wrapper.toJSONString() + "\n");
    }

    /**
     * 容错提取 analyst 的 chat / user 回答正文。
     *
     * <p>模型经常输出不合法 JSON：content 里带未转义的中文引号、回答超长被网关截断等，
     * 严格解析（fastjson）必然失败。这里与内核链路 {@code DrawioRuntime.extractChatAnswer}
     * 保持同一策略：</p>
     * <ol>
     *   <li>先尝试严格解析，成功且 type 为 chat/user 时取 content；</li>
     *   <li>失败则退化到「第一个引号之后 ~ 最后一个引号/结尾」的文本提取，
     *       过滤掉内部绘图分析（不含 type 字段的纯文本不补发）；</li>
     *   <li>开头就带 "type": "chat" 而字符串被截断时，直接把可读部分交给用户，
     *       宁可回答略短，也不能什么都不发。</li>
     * </ol>
     */
    private String extractChatAnswerLenient(String text) {
        if (StringUtils.isBlank(text)) {
            return null;
        }
        // 1) 严格解析
        if (text.startsWith("{")) {
            try {
                com.alibaba.fastjson.JSONObject json = com.alibaba.fastjson.JSON.parseObject(text);
                if (json != null) {
                    String type = json.getString("type");
                    if (!"chat".equals(type) && !"user".equals(type)) {
                        return null; // 内部绘图分析：明确不补发
                    }
                    String content = json.getString("content");
                    if (StringUtils.isBlank(content)) {
                        content = json.getString("message");
                    }
                    return StringUtils.isBlank(content) ? null : content;
                }
            } catch (Exception ignored) {
                // 落到容错提取
            }
        }

        // 2) 容错提取：必须是回答类 JSON（有 "type": "chat"/"user" 标记），否则不补发
        java.util.regex.Matcher typeMatcher = CHAT_TYPE_MARK.matcher(text);
        if (!typeMatcher.find()) {
            return null;
        }

        int contentKey = text.indexOf("\"content\"");
        if (contentKey < 0) {
            contentKey = text.indexOf("\"message\"");
        }
        if (contentKey < 0) {
            return null;
        }
        int colon = text.indexOf(':', contentKey);
        if (colon < 0) {
            return null;
        }
        int start = text.indexOf('"', colon + 1);
        if (start < 0) {
            return null;
        }
        // 取到最后一个引号（被截断时可能没有闭合引号，取到结尾）
        int end = text.lastIndexOf('"');
        String body = end > start ? text.substring(start + 1, end) : text.substring(start + 1);
        // 去掉被截断残留的转义序列与 JSON 语法尾巴
        body = body.replaceAll("\\\\n", "\n")
                .replaceAll("\\\\t", "  ")
                .replaceAll("\\\\\"", "\"")
                .replaceAll("\\\\u[0-9a-fA-F]{0,4}$", "")
                .trim();
        // 截断残留的未闭合 markdown/JSON 语法尾巴：去掉最后半截片段
        if (body.endsWith("\\") || body.endsWith(":")) {
            body = body.substring(0, body.length() - 1).trim();
        }
        return body.isBlank() ? null : body;
    }

    /** 回答类 JSON 的 type 标记（chat / user / assistant）。 */
    private static final java.util.regex.Pattern CHAT_TYPE_MARK =
            java.util.regex.Pattern.compile("\"type\"\\s*:\\s*\"(chat|user|assistant)\"");

    /**
     * 请求附件 → ADK inline data。非法 base64 的条目跳过，不影响文本输入。
     */
    private static List<cn.szenith.ai.domain.agent.model.entity.ChatCommandEntity.Content.InlineData> toInlineData(
            List<ChatRequestDTO.Attachment> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return null;
        }
        List<cn.szenith.ai.domain.agent.model.entity.ChatCommandEntity.Content.InlineData> result =
                new java.util.ArrayList<>();
        for (ChatRequestDTO.Attachment attachment : attachments) {
            if (attachment == null || StringUtils.isBlank(attachment.getDataBase64())) {
                continue;
            }
            try {
                byte[] bytes = java.util.Base64.getDecoder().decode(attachment.getDataBase64());
                if (bytes.length == 0) {
                    continue;
                }
                result.add(new cn.szenith.ai.domain.agent.model.entity.ChatCommandEntity.Content.InlineData(
                        bytes,
                        StringUtils.isBlank(attachment.getMimeType())
                                ? "application/octet-stream" : attachment.getMimeType()));
            } catch (IllegalArgumentException ignored) {
                // 单个附件损坏：跳过
            }
        }
        return result.isEmpty() ? null : result;
    }

}
