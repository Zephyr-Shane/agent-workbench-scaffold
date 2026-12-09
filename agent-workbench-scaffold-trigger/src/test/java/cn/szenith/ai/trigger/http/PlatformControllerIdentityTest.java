package cn.szenith.ai.trigger.http;

import cn.szenith.ai.api.dto.PlatformSessionDTO;
import cn.szenith.ai.infrastructure.dao.IPlatformAssetDao;
import cn.szenith.ai.infrastructure.dao.IPlatformModelConfigDao;
import cn.szenith.ai.infrastructure.dao.IPlatformSessionDao;
import cn.szenith.ai.infrastructure.dao.IPlatformUserDao;
import cn.szenith.ai.trigger.security.AuthUser;
import cn.szenith.ai.trigger.security.JwtProperties;
import cn.szenith.ai.trigger.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 身份归属回归用例：所有查询/写入必须使用 token 中的 userId，
 * 忽略请求体/查询参数里客户端伪造的 userId。
 */
class PlatformControllerIdentityTest {

    private PlatformController controller;
    private IPlatformSessionDao sessionDao;
    private IPlatformModelConfigDao modelConfigDao;
    private IPlatformAssetDao assetDao;
    private cn.szenith.ai.domain.platform.service.ConversationService conversationService;
    private cn.szenith.ai.domain.platform.service.ArtifactService artifactService;

    @BeforeEach
    void setUp() {
        controller = new PlatformController();
        sessionDao = mock(IPlatformSessionDao.class);
        modelConfigDao = mock(IPlatformModelConfigDao.class);
        assetDao = mock(IPlatformAssetDao.class);
        IPlatformUserDao userDao = mock(IPlatformUserDao.class);
        JwtService jwtService = mock(JwtService.class);
        JwtProperties jwtProperties = new JwtProperties();
        conversationService = mock(cn.szenith.ai.domain.platform.service.ConversationService.class);
        artifactService = mock(cn.szenith.ai.domain.platform.service.ArtifactService.class);

        ReflectionTestUtils.setField(controller, "platformSessionDao", sessionDao);
        ReflectionTestUtils.setField(controller, "platformModelConfigDao", modelConfigDao);
        ReflectionTestUtils.setField(controller, "platformAssetDao", assetDao);
        ReflectionTestUtils.setField(controller, "platformUserDao", userDao);
        ReflectionTestUtils.setField(controller, "jwtService", jwtService);
        ReflectionTestUtils.setField(controller, "jwtProperties", jwtProperties);
        ReflectionTestUtils.setField(controller, "conversationService", conversationService);
        ReflectionTestUtils.setField(controller, "artifactService", artifactService);

        loginAs(AuthUser.official("alice", "Alice"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void loginAs(AuthUser user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, Collections.emptyList()));
    }

    @Test
    void sessionListUsesTokenUser() {
        when(sessionDao.listByUserAndType("alice", "drawio")).thenReturn(List.of());

        controller.sessionList("drawio");

        verify(sessionDao).listByUserAndType("alice", "drawio");
        verify(sessionDao, never()).listByUserAndType("bob", "drawio");
    }

    @Test
    void sessionDeleteUsesTokenUserAndCascadesOnlyWhenOwned() {
        when(sessionDao.deleteBySessionKey("session-1", "alice")).thenReturn(1);

        PlatformSessionDTO dto = PlatformSessionDTO.builder()
                .sessionKey("session-1")
                .userId("bob")
                .agentType("drawio")
                .build();

        var response = controller.sessionDelete(dto);

        verify(sessionDao).deleteBySessionKey("session-1", "alice");
        verify(assetDao).deleteBySessionKey("session-1");
        assertTrue(response.getData());
    }

    @Test
    void sessionDeleteDoesNotCascadeWhenNotOwned() {
        when(sessionDao.deleteBySessionKey("session-1", "alice")).thenReturn(0);

        PlatformSessionDTO dto = PlatformSessionDTO.builder()
                .sessionKey("session-1")
                .userId("alice")
                .agentType("drawio")
                .build();

        var response = controller.sessionDelete(dto);

        verify(assetDao, never()).deleteBySessionKey("session-1");
        assertEquals("0001", response.getCode());
    }

    @Test
    void assetListUsesTokenUser() {
        when(assetDao.listBySession("alice", "session-1")).thenReturn(List.of());

        controller.assetList("session-1");

        verify(assetDao).listBySession("alice", "session-1");
    }

    @Test
    void guestCannotWriteModelConfig() {
        loginAs(AuthUser.guest());

        var response = controller.modelConfigList();

        assertTrue(response.getData().isEmpty());
        verifyNoInteractions(modelConfigDao);
    }

    @Test
    void deviceScopedGuestSessionsUseDeviceBucket() {
        loginAs(AuthUser.guest("device-abc"));
        when(sessionDao.listByUserAndType("guest_device-abc", "drawio")).thenReturn(List.of());

        controller.sessionList("drawio");

        verify(sessionDao).listByUserAndType("guest_device-abc", "drawio");
        verify(sessionDao, never()).listByUserAndType("guest", "drawio");
    }

    @Test
    void sessionDeleteCascadesKernelConversationWhenProvided() {
        loginAs(AuthUser.guest("device-abc"));
        when(sessionDao.deleteBySessionKey("session-1", "guest_device-abc")).thenReturn(1);

        PlatformSessionDTO dto = PlatformSessionDTO.builder()
                .sessionKey("session-1")
                .agentType("drawio")
                .kernelConversationId("conv-1")
                .build();

        controller.sessionDelete(dto);

        verify(conversationService).delete("ws_guest_device-abc", "conv-1");
        verify(artifactService).deleteByConversation("ws_guest_device-abc", "conv-1");
    }
}
