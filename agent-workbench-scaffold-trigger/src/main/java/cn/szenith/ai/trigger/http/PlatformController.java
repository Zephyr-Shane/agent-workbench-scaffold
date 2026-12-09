package cn.szenith.ai.trigger.http;

import cn.szenith.ai.api.dto.PlatformAssetDTO;
import cn.szenith.ai.api.dto.PlatformLoginRequestDTO;
import cn.szenith.ai.api.dto.PlatformLoginResponseDTO;
import cn.szenith.ai.api.dto.PlatformModelConfigDTO;
import cn.szenith.ai.api.dto.PlatformModelConfigSaveRequestDTO;
import cn.szenith.ai.api.dto.PlatformSessionDTO;
import cn.szenith.ai.api.response.Response;
import cn.szenith.ai.infrastructure.dao.IPlatformAssetDao;
import cn.szenith.ai.infrastructure.dao.IPlatformModelConfigDao;
import cn.szenith.ai.infrastructure.dao.IPlatformSessionDao;
import cn.szenith.ai.infrastructure.dao.IPlatformUserDao;
import cn.szenith.ai.infrastructure.dao.po.PlatformAssetPO;
import cn.szenith.ai.infrastructure.dao.po.PlatformModelConfigPO;
import cn.szenith.ai.infrastructure.dao.po.PlatformSessionPO;
import cn.szenith.ai.infrastructure.dao.po.PlatformUserPO;
import cn.szenith.ai.trigger.security.AuthContext;
import cn.szenith.ai.trigger.security.AuthUser;
import cn.szenith.ai.trigger.security.JwtProperties;
import cn.szenith.ai.trigger.security.JwtService;
import cn.szenith.ai.types.enums.ResponseCode;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 平台基础能力：登录（游客/正式账号）、会话持久化、模型配置持久化。
 *
 * 登录规则：
 *  - admin/admin 演示账号 -> 游客身份（固定 guest），会话统一归档到游客类别；
 *  - 正式账号 -> platform_user 表校验（无注册，账号由 SQL 预置），会话归属对应账号。
 *
 * 模型配置规则：
 *  - 游客的自定义模型配置仅存浏览器 localStorage，不落库；
 *  - 正式账号的自定义模型配置落库并归属对应账号。
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/platform")
public class PlatformController {

    private static final String USER_TYPE_GUEST = "guest";
    private static final String USER_TYPE_OFFICIAL = "official";

    @Resource
    private IPlatformUserDao platformUserDao;
    @Resource
    private IPlatformSessionDao platformSessionDao;
    @Resource
    private IPlatformModelConfigDao platformModelConfigDao;
    @Resource
    private IPlatformAssetDao platformAssetDao;
    @Resource
    private JwtService jwtService;
    @Resource
    private JwtProperties jwtProperties;
    @Resource
    private cn.szenith.ai.domain.platform.service.ConversationService conversationService;
    @Resource
    private cn.szenith.ai.domain.platform.service.ArtifactService artifactService;

    // ============================== 登录 ==============================

    @PostMapping("login")
    public Response<PlatformLoginResponseDTO> login(@RequestBody PlatformLoginRequestDTO requestDTO,
                                                    HttpServletResponse response) {
        try {
            if (requestDTO == null || StringUtils.isBlank(requestDTO.getUsername()) || StringUtils.isBlank(requestDTO.getPassword())) {
                return Response.<PlatformLoginResponseDTO>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info("请输入账号与密码")
                        .build();
            }

            final PlatformLoginResponseDTO loginResult;
            final AuthUser authUser;

            // 1. 演示账号：admin/admin -> 游客身份，按浏览器设备号归档
            //    （同一设备复用同一份数据；没有设备号时退回共享 guest 桶，兼容旧客户端）
            if ("admin".equals(requestDTO.getUsername()) && "admin".equals(requestDTO.getPassword())) {
                String deviceId = StringUtils.trimToEmpty(requestDTO.getDeviceId());
                authUser = deviceId.isEmpty() ? AuthUser.guest() : AuthUser.guest(deviceId);
                loginResult = PlatformLoginResponseDTO.builder()
                        .user(authUser.userId())
                        .userType(USER_TYPE_GUEST)
                        .displayName("游客")
                        .build();
            } else {
                // 2. 正式账号：查库校验（密码 SHA-256）
                PlatformUserPO userPO = platformUserDao.findByUsername(requestDTO.getUsername().trim());
                if (userPO == null || !DigestUtils.sha256Hex(requestDTO.getPassword()).equalsIgnoreCase(userPO.getPasswordHash())) {
                    return Response.<PlatformLoginResponseDTO>builder()
                            .code(ResponseCode.UN_ERROR.getCode())
                            .info("账号或密码错误")
                            .build();
                }

                String displayName = userPO.getDisplayName() == null ? userPO.getUsername() : userPO.getDisplayName();
                authUser = AuthUser.official(userPO.getUsername(), displayName);
                loginResult = PlatformLoginResponseDTO.builder()
                        .user(userPO.getUsername())
                        .userType(userPO.getUserType() == null ? USER_TYPE_OFFICIAL : userPO.getUserType())
                        .displayName(displayName)
                        .build();
            }

            writeAuthCookie(response, authUser);
            return Response.<PlatformLoginResponseDTO>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(loginResult)
                    .build();
        } catch (Exception e) {
            log.error("登录失败 username:{}", requestDTO == null ? null : requestDTO.getUsername(), e);
            return Response.<PlatformLoginResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("登录失败，请稍后重试")
                    .build();
        }
    }

    @PostMapping("logout")
    public Response<Boolean> logout(HttpServletResponse response) {
        clearAuthCookie(response);
        return Response.<Boolean>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(true)
                .build();
    }

    @GetMapping("me")
    public Response<PlatformLoginResponseDTO> me() {
        AuthUser user = AuthContext.require();
        return Response.<PlatformLoginResponseDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(PlatformLoginResponseDTO.builder()
                        .user(user.userId())
                        .userType(user.userType())
                        .displayName(user.displayName())
                        .build())
                .build();
    }

    private void writeAuthCookie(HttpServletResponse response, AuthUser user) {
        ResponseCookie cookie = ResponseCookie.from(jwtProperties.getCookieName(), jwtService.issue(user))
                .httpOnly(true)
                .secure(jwtProperties.isCookieSecure())
                .sameSite(jwtProperties.getCookieSameSite())
                .path("/")
                .maxAge(Duration.ofSeconds(jwtService.getTtlSeconds()))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearAuthCookie(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(jwtProperties.getCookieName(), "")
                .httpOnly(true)
                .secure(jwtProperties.isCookieSecure())
                .sameSite(jwtProperties.getCookieSameSite())
                .path("/")
                .maxAge(Duration.ZERO)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    // ============================== 会话持久化 ==============================

    @GetMapping("session/list")
    public Response<List<PlatformSessionDTO>> sessionList(@RequestParam("agentType") String agentType) {
        try {
            String userId = AuthContext.userId();
            if (StringUtils.isBlank(agentType)) {
                return Response.<List<PlatformSessionDTO>>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info(ResponseCode.ILLEGAL_PARAMETER.getInfo())
                        .build();
            }
            List<PlatformSessionPO> pos = platformSessionDao.listByUserAndType(userId, agentType);
            List<PlatformSessionDTO> dtos = pos.stream().map(this::toSessionDTO).collect(Collectors.toList());
            return Response.<List<PlatformSessionDTO>>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(dtos)
                    .build();
        } catch (Exception e) {
            log.error("查询会话列表失败 userId:{} agentType:{}", currentUserId(), agentType, e);
            // 数据库不可用时返回空列表，前端自动降级为浏览器本地缓存
            return Response.<List<PlatformSessionDTO>>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(Collections.emptyList())
                    .build();
        }
    }

    @PostMapping("session/save")
    public Response<Boolean> sessionSave(@RequestBody PlatformSessionDTO dto) {
        try {
            AuthUser currentUser = AuthContext.require();
            if (dto == null || StringUtils.isBlank(dto.getSessionKey())
                    || StringUtils.isBlank(dto.getAgentType())) {
                return Response.<Boolean>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info(ResponseCode.ILLEGAL_PARAMETER.getInfo())
                        .build();
            }
            // 归属由 token 决定，忽略客户端传入的 userId / userType
            dto.setUserId(currentUser.userId());
            dto.setUserType(currentUser.userType());
            PlatformSessionPO po = toSessionPO(dto);
            // 归并防线：同一逻辑会话（backendSessionId 相同）换 sessionKey 重复保存时，
            // 更新到已有记录（保留原 key）而非插入第二条，保证 DB 中一逻辑会话一条记录
            if (StringUtils.isNotBlank(po.getBackendSessionId())) {
                PlatformSessionPO existing = platformSessionDao.findByBackendSessionId(
                        po.getUserId(), po.getAgentType(), po.getBackendSessionId(), po.getSessionKey());
                if (existing != null) {
                    po.setSessionKey(existing.getSessionKey());
                }
            }
            platformSessionDao.upsert(po);
            return Response.<Boolean>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(true)
                    .build();
        } catch (Exception e) {
            log.error("保存会话失败 sessionKey:{} userId:{}", dto == null ? null : dto.getSessionKey(), dto == null ? null : dto.getUserId(), e);
            return Response.<Boolean>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @PostMapping("session/delete")
    public Response<Boolean> sessionDelete(@RequestBody PlatformSessionDTO dto) {
        try {
            String userId = AuthContext.userId();
            if (dto == null || StringUtils.isBlank(dto.getSessionKey())) {
                return Response.<Boolean>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info(ResponseCode.ILLEGAL_PARAMETER.getInfo())
                        .build();
            }
            int deleted = platformSessionDao.deleteBySessionKey(dto.getSessionKey(), userId);
            if (deleted == 0) {
                // 会话不存在或不属于当前用户，统一按资源不存在处理，避免探测
                return Response.<Boolean>builder()
                        .code(ResponseCode.UN_ERROR.getCode())
                        .info("会话不存在")
                        .data(false)
                        .build();
            }
            // 级联清理该会话的资产快照，避免孤儿数据（已确认会话归属）
            platformAssetDao.deleteBySessionKey(dto.getSessionKey());
            // 级联删除内核 conversation：前端会带上本地关联的 conversationId。
            // 不删的话 /kernel/conversations 与历史产物会继续残留（表现为「删了还能从最近创作点进去」）。
            if (StringUtils.isNotBlank(dto.getKernelConversationId())) {
                String workspaceId = AuthContext.require().workspaceId();
                artifactService.deleteByConversation(workspaceId, dto.getKernelConversationId());
                conversationService.delete(workspaceId, dto.getKernelConversationId());
            }
            return Response.<Boolean>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(true)
                    .build();
        } catch (Exception e) {
            log.error("删除会话失败 sessionKey:{} userId:{}", dto == null ? null : dto.getSessionKey(), dto == null ? null : dto.getUserId(), e);
            return Response.<Boolean>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    // ============================== 模型配置持久化（仅正式账号） ==============================

    @GetMapping("model-config/list")
    public Response<List<PlatformModelConfigDTO>> modelConfigList() {
        try {
            AuthUser currentUser = AuthContext.require();
            // 游客的模型配置只存浏览器 localStorage，不落库
            if (currentUser.isGuest()) {
                return Response.<List<PlatformModelConfigDTO>>builder()
                        .code(ResponseCode.SUCCESS.getCode())
                        .info(ResponseCode.SUCCESS.getInfo())
                        .data(Collections.emptyList())
                        .build();
            }
            String userId = currentUser.userId();
            List<PlatformModelConfigPO> pos = platformModelConfigDao.listByUser(userId);
            List<PlatformModelConfigDTO> dtos = pos.stream().map(this::toModelConfigDTO).collect(Collectors.toList());
            return Response.<List<PlatformModelConfigDTO>>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(dtos)
                    .build();
        } catch (Exception e) {
            log.error("查询模型配置失败 userId:{}", currentUserId(), e);
            return Response.<List<PlatformModelConfigDTO>>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(Collections.emptyList())
                    .build();
        }
    }

    @PostMapping("model-config/save")
    public Response<Boolean> modelConfigSave(@RequestBody PlatformModelConfigSaveRequestDTO requestDTO) {
        try {
            AuthUser currentUser = AuthContext.require();
            if (currentUser.isGuest()) {
                return Response.<Boolean>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info("游客不支持云端模型配置")
                        .build();
            }
            if (requestDTO == null || requestDTO.getConfigs() == null) {
                return Response.<Boolean>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info(ResponseCode.ILLEGAL_PARAMETER.getInfo())
                        .build();
            }
            requestDTO.setUserId(currentUser.userId());
            for (PlatformModelConfigDTO config : requestDTO.getConfigs()) {
                if (config == null || StringUtils.isBlank(config.getConfigKey())) continue;
                platformModelConfigDao.upsert(toModelConfigPO(requestDTO.getUserId(), config));
            }
            return Response.<Boolean>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(true)
                    .build();
        } catch (Exception e) {
            log.error("保存模型配置失败 userId:{}", requestDTO == null ? null : requestDTO.getUserId(), e);
            return Response.<Boolean>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @PostMapping("model-config/delete")
    public Response<Boolean> modelConfigDelete(@RequestBody PlatformModelConfigDTO dto) {
        try {
            AuthUser currentUser = AuthContext.require();
            if (currentUser.isGuest()) {
                return Response.<Boolean>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info("游客不支持云端模型配置")
                        .build();
            }
            if (dto == null || StringUtils.isBlank(dto.getConfigKey())) {
                return Response.<Boolean>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info(ResponseCode.ILLEGAL_PARAMETER.getInfo())
                        .build();
            }
            dto.setUserId(currentUser.userId());
            platformModelConfigDao.deleteByConfigKey(dto.getUserId(), dto.getConfigKey());
            return Response.<Boolean>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(true)
                    .build();
        } catch (Exception e) {
            log.error("删除模型配置失败", e);
            return Response.<Boolean>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    // ============================== 转换 ==============================

    /**
     * 会话归属判断：会话尚未落库时允许创建快照；已落库时必须属于当前用户。
     */
    private String currentUserId() {
        AuthUser user = AuthContext.current();
        return user == null ? "-" : user.userId();
    }

    private boolean ownsSession(String sessionKey, String userId) {
        int total = platformSessionDao.countBySessionKey(sessionKey);
        if (total == 0) {
            return true;
        }
        return platformSessionDao.countBySessionKeyAndUser(sessionKey, userId) > 0;
    }

    private PlatformSessionDTO toSessionDTO(PlatformSessionPO po) {
        return PlatformSessionDTO.builder()
                .sessionKey(po.getSessionKey())
                .userId(po.getUserId())
                .userType(po.getUserType())
                .agentType(po.getAgentType())
                .agentId(po.getAgentId())
                .backendSessionId(po.getBackendSessionId())
                .title(po.getTitle())
                .messagesJson(po.getMessagesJson())
                .drawioXml(po.getDrawioXml())
                .manualEditedAt(po.getManualEditedAt())
                .pptJson(po.getPptJson())
                .lastModified(po.getLastModified())
                .build();
    }

    private PlatformSessionPO toSessionPO(PlatformSessionDTO dto) {
        return PlatformSessionPO.builder()
                .sessionKey(dto.getSessionKey())
                .userId(dto.getUserId())
                .userType(dto.getUserType())
                .agentType(dto.getAgentType())
                .agentId(dto.getAgentId())
                .backendSessionId(dto.getBackendSessionId())
                .title(dto.getTitle())
                .messagesJson(dto.getMessagesJson())
                .drawioXml(dto.getDrawioXml())
                .manualEditedAt(dto.getManualEditedAt())
                .pptJson(dto.getPptJson())
                .lastModified(dto.getLastModified() == null ? 0L : dto.getLastModified())
                .build();
    }

    private PlatformModelConfigDTO toModelConfigDTO(PlatformModelConfigPO po) {
        return PlatformModelConfigDTO.builder()
                .configKey(po.getConfigKey())
                .name(po.getName())
                .baseUrl(po.getBaseUrl())
                .apiKey(po.getApiKey())
                .completionsPath(po.getCompletionsPath())
                .model(po.getModel())
                .enabled(po.getEnabled() != null && po.getEnabled() == 1)
                .selected(po.getSelected() != null && po.getSelected() == 1)
                .build();
    }

    private PlatformModelConfigPO toModelConfigPO(String userId, PlatformModelConfigDTO dto) {
        return PlatformModelConfigPO.builder()
                .userId(userId)
                .configKey(dto.getConfigKey())
                .name(dto.getName())
                .baseUrl(dto.getBaseUrl())
                .apiKey(dto.getApiKey())
                .completionsPath(dto.getCompletionsPath())
                .model(dto.getModel())
                .enabled(Boolean.TRUE.equals(dto.getEnabled()) ? 1 : 0)
                .selected(Boolean.TRUE.equals(dto.getSelected()) ? 1 : 0)
                .build();
    }

    /**
     * 会话资产历史：保存快照（agent 每次生成图表/PPT 后由前端调用）
     */
    @PostMapping("asset/save")
    public Response<Long> assetSave(@RequestBody PlatformAssetDTO dto) {
        try {
            String userId = AuthContext.userId();
            if (dto == null || StringUtils.isBlank(dto.getSessionKey())
                    || StringUtils.isBlank(dto.getAgentType()) || StringUtils.isBlank(dto.getContent())) {
                return Response.<Long>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info(ResponseCode.ILLEGAL_PARAMETER.getInfo())
                        .build();
            }
            // 归属校验：会话已存在但不属于当前用户时拒绝写入
            if (!ownsSession(dto.getSessionKey(), userId)) {
                return Response.<Long>builder()
                        .code(ResponseCode.UN_ERROR.getCode())
                        .info("会话不存在")
                        .build();
            }
            dto.setUserId(userId);
            // 单会话快照上限 50 条：超出先删最旧再插入（写入侧治理，防无限增长）
            long count = platformAssetDao.countBySession(dto.getSessionKey());
            if (count >= 50) {
                platformAssetDao.deleteOldest(dto.getSessionKey(), (int) (count - 49));
            }
            PlatformAssetPO po = PlatformAssetPO.builder()
                    .sessionKey(dto.getSessionKey())
                    .userId(dto.getUserId())
                    .agentType(dto.getAgentType())
                    .assetType(StringUtils.defaultIfBlank(dto.getAssetType(), dto.getAgentType() + "_xml"))
                    .summary(StringUtils.defaultIfBlank(dto.getSummary(), null))
                    .content(dto.getContent())
                    .createdAt(dto.getCreatedAt() != null ? dto.getCreatedAt() : System.currentTimeMillis())
                    .build();
            platformAssetDao.insert(po);
            // 回传快照 id，前端消息只保存引用，内容按需拉取
            return Response.<Long>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(po.getId())
                    .build();
        } catch (Exception e) {
            log.error("保存资产快照失败 sessionKey:{} userId:{}", dto == null ? null : dto.getSessionKey(), dto == null ? null : dto.getUserId(), e);
            return Response.<Long>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    /**
     * 会话资产历史：查询某会话的快照列表（按时间倒序，最多 50 条）
     */
    @GetMapping("asset/list")
    public Response<List<PlatformAssetDTO>> assetList(@RequestParam("sessionKey") String sessionKey) {
        try {
            String userId = AuthContext.userId();
            if (StringUtils.isBlank(sessionKey)) {
                return Response.<List<PlatformAssetDTO>>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info(ResponseCode.ILLEGAL_PARAMETER.getInfo())
                        .data(Collections.emptyList())
                        .build();
            }
            List<PlatformAssetDTO> list = platformAssetDao.listBySession(userId, sessionKey).stream()
                    .map(po -> PlatformAssetDTO.builder()
                            .id(po.getId())
                            .sessionKey(po.getSessionKey())
                            .userId(po.getUserId())
                            .agentType(po.getAgentType())
                            .assetType(po.getAssetType())
                            .summary(po.getSummary())
                            .content(po.getContent())
                            .createdAt(po.getCreatedAt())
                            .build())
                    .collect(Collectors.toList());
            return Response.<List<PlatformAssetDTO>>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(list)
                    .build();
        } catch (Exception e) {
            log.error("查询资产历史失败 sessionKey:{} userId:{}", sessionKey, currentUserId(), e);
            // 数据库不可用时返回空列表，前端降级为空历史
            return Response.<List<PlatformAssetDTO>>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(Collections.emptyList())
                    .build();
        }
    }

}
