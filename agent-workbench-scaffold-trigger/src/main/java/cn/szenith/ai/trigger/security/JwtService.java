package cn.szenith.ai.trigger.security;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * JWT 签发与校验。
 *
 * <p>token 只承载身份与租户信息，不携带密码、API Key 等敏感数据。</p>
 */
@Service
public class JwtService {

    private static final String CLAIM_USER_TYPE = "ut";
    private static final String CLAIM_DISPLAY_NAME = "dn";
    private static final String CLAIM_WORKSPACE = "ws";

    private final Algorithm algorithm;
    private final JWTVerifier verifier;
    private final long ttlSeconds;
    private final String cookieName;

    public JwtService(JwtProperties properties) {
        String secret = properties.getSecret();
        if (StringUtils.isBlank(secret) || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "ai.security.jwt.secret 未配置或长度不足 32 字节；请通过 JWT_SECRET 环境变量注入");
        }
        this.algorithm = Algorithm.HMAC256(secret);
        this.verifier = JWT.require(algorithm).build();
        this.ttlSeconds = properties.getTtlSeconds();
        this.cookieName = properties.getCookieName();
    }

    public String issue(AuthUser user) {
        Instant now = Instant.now();
        return JWT.create()
                .withSubject(user.userId())
                .withClaim(CLAIM_USER_TYPE, user.userType())
                .withClaim(CLAIM_DISPLAY_NAME, user.displayName())
                .withClaim(CLAIM_WORKSPACE, user.workspaceId())
                .withIssuedAt(Date.from(now))
                .withExpiresAt(Date.from(now.plusSeconds(ttlSeconds)))
                .withJWTId(UUID.randomUUID().toString())
                .sign(algorithm);
    }

    /**
     * 校验并解析 token。
     *
     * @throws JWTVerificationException 签名错误、过期或格式非法
     */
    public AuthUser verify(String token) {
        DecodedJWT jwt = verifier.verify(token);
        String userId = jwt.getSubject();
        if (StringUtils.isBlank(userId)) {
            throw new JWTVerificationException("token 缺少 subject");
        }
        String userType = jwt.getClaim(CLAIM_USER_TYPE).asString();
        if (StringUtils.isBlank(userType)) {
            userType = AuthUser.TYPE_OFFICIAL;
        }
        String displayName = jwt.getClaim(CLAIM_DISPLAY_NAME).asString();
        String workspaceId = jwt.getClaim(CLAIM_WORKSPACE).asString();
        if (StringUtils.isBlank(workspaceId)) {
            // 旧 token 兼容：游客历史上固定 ws_guest；新游客 token 已带设备级 ws_guest_<id>
            workspaceId = AuthUser.TYPE_GUEST.equals(userType) ? "ws_guest" : "ws_" + userId;
        }
        return new AuthUser(userId, userType, displayName, workspaceId);
    }

    public long getTtlSeconds() {
        return ttlSeconds;
    }

    public String getCookieName() {
        return cookieName;
    }
}
