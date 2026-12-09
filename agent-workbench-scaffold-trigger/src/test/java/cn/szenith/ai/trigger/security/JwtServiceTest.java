package cn.szenith.ai.trigger.security;

import com.auth0.jwt.exceptions.JWTVerificationException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JWT 签发与校验回归用例，对应 P1-05 / P1-13。
 */
class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-0123456789abcdef-0123456789";

    private JwtService service() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(SECRET);
        properties.setTtlSeconds(3600);
        return new JwtService(properties);
    }

    @Test
    void issuesAndVerifiesOfficialUser() {
        JwtService jwtService = service();
        AuthUser user = AuthUser.official("alice", "Alice");

        AuthUser parsed = jwtService.verify(jwtService.issue(user));

        assertEquals("alice", parsed.userId());
        assertEquals(AuthUser.TYPE_OFFICIAL, parsed.userType());
        assertEquals("Alice", parsed.displayName());
        assertEquals("ws_alice", parsed.workspaceId());
    }

    @Test
    void issuesAndVerifiesGuest() {
        JwtService jwtService = service();

        AuthUser parsed = jwtService.verify(jwtService.issue(AuthUser.guest()));

        assertEquals("guest", parsed.userId());
        assertEquals(AuthUser.TYPE_GUEST, parsed.userType());
        assertEquals("ws_guest", parsed.workspaceId());
    }

    @Test
    void issuesAndVerifiesDeviceScopedGuest() {
        JwtService jwtService = service();

        AuthUser parsed = jwtService.verify(jwtService.issue(AuthUser.guest("device-abc")));

        assertEquals("guest_device-abc", parsed.userId());
        assertEquals(AuthUser.TYPE_GUEST, parsed.userType());
        assertEquals("ws_guest_device-abc", parsed.workspaceId());
    }

    @Test
    void differentDevicesGetIsolatedGuestIdentity() {
        JwtService jwtService = service();

        AuthUser first = jwtService.verify(jwtService.issue(AuthUser.guest("device-a")));
        AuthUser second = jwtService.verify(jwtService.issue(AuthUser.guest("device-b")));

        assertTrue(!first.userId().equals(second.userId()));
        assertTrue(!first.workspaceId().equals(second.workspaceId()));
    }

    @Test
    void blankDeviceIdFallsBackToSharedGuest() {
        assertEquals("guest", AuthUser.guest("").userId());
        assertEquals("guest", AuthUser.guest("   ").userId());
        assertEquals("guest", AuthUser.guest(null).userId());
    }

    /**
     * deviceId 由客户端上报，长度不可控；派生出的 workspaceId 必须始终能落进
     * VARCHAR(64) 的 workspace_id 列，否则内核会话创建会 500
     * （Data too long for column 'workspace_id'）。
     */
    @Test
    void overlongDeviceIdStaysWithinWorkspaceIdColumnLimit() {
        String hugeDeviceId = "d".repeat(500);

        AuthUser user = AuthUser.guest(hugeDeviceId);

        assertTrue(user.workspaceId().length() <= 64,
                "workspaceId 超长会撑爆 workspace_id 列: " + user.workspaceId().length());
        assertTrue(user.userId().length() <= 64,
                "userId 超长会撑爆 user_id 列: " + user.userId().length());
        assertTrue(user.userId().startsWith(AuthUser.GUEST_PREFIX));
    }

    /** 超长 deviceId 走摘要归一化，同一设备仍必须映射到同一个桶。 */
    @Test
    void overlongDeviceIdIsNormalizedDeterministically() {
        String hugeDeviceId = "x".repeat(200);

        assertEquals(AuthUser.guest(hugeDeviceId).workspaceId(),
                AuthUser.guest(hugeDeviceId).workspaceId());
        assertTrue(!AuthUser.guest(hugeDeviceId).workspaceId()
                .equals(AuthUser.guest("y".repeat(200)).workspaceId()));
    }

    /** 正常 32 位 deviceId（crypto.randomUUID 去横线）必须原样保留。 */
    @Test
    void normalDeviceIdIsNotMangled() {
        String uuidHex = "85147840b7864863bcd7699a3bfed0b0";

        AuthUser user = AuthUser.guest(uuidHex);

        assertEquals("guest_" + uuidHex, user.userId());
        assertEquals("ws_guest_" + uuidHex, user.workspaceId());
        assertEquals(41, user.workspaceId().length());
    }

    @Test
    void rejectsTamperedToken() {
        JwtService jwtService = service();
        String token = jwtService.issue(AuthUser.official("alice", "Alice"));
        String tampered = token.substring(0, token.length() - 2) + "xx";

        assertThrows(JWTVerificationException.class, () -> jwtService.verify(tampered));
    }

    @Test
    void rejectsTokenSignedByAnotherSecret() {
        JwtService issuer = service();
        String token = issuer.issue(AuthUser.official("alice", "Alice"));

        JwtProperties other = new JwtProperties();
        other.setSecret("another-secret-0123456789abcdef-0123456789");
        other.setTtlSeconds(3600);

        assertThrows(JWTVerificationException.class, () -> new JwtService(other).verify(token));
    }

    @Test
    void rejectsExpiredToken() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(SECRET);
        properties.setTtlSeconds(-60);
        JwtService jwtService = new JwtService(properties);

        String expired = jwtService.issue(AuthUser.guest());

        assertThrows(JWTVerificationException.class, () -> jwtService.verify(expired));
    }

    @Test
    void rejectsShortSecret() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret("too-short");

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> new JwtService(properties));
        assertTrue(ex.getMessage().contains("JWT_SECRET"));
    }
}
