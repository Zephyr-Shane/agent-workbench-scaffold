package cn.szenith.ai.trigger.security;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * JWT 与鉴权相关配置。
 *
 * <p>生产环境必须通过 {@code JWT_SECRET} 注入，长度 ≥ 32 字节。
 * 开发环境可回落到 {@code application-dev.yml} 中的本地默认值。</p>
 */
@Data
@ConfigurationProperties(prefix = "ai.security.jwt")
public class JwtProperties {

    /** HMAC256 密钥，长度 ≥ 32 字节 */
    private String secret;

    /** token 有效期（秒），默认 2 小时 */
    private long ttlSeconds = 7200;

    /** 会话 Cookie 名称 */
    private String cookieName = "ai_session";

    /** 是否只允许 https 传输 Cookie；生产必须为 true */
    private boolean cookieSecure = false;

    /** Cookie SameSite 属性 */
    private String cookieSameSite = "Lax";

    /** 允许的前端 Origin 白名单 */
    private List<String> allowedOrigins = new ArrayList<>(List.of("http://localhost:3000", "http://127.0.0.1:3000"));
}
