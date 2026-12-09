package cn.szenith.ai.trigger.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 从 SecurityContext 读取当前用户。
 *
 * <p>业务代码统一通过本类取身份，禁止再信任请求体/查询参数中的 {@code userId}。</p>
 */
public final class AuthContext {

    private AuthContext() {
    }

    public static AuthUser current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthUser user)) {
            return null;
        }
        return user;
    }

    public static AuthUser require() {
        AuthUser user = current();
        if (user == null) {
            throw new IllegalStateException("未认证的上下文，不应在鉴权过滤器之前调用");
        }
        return user;
    }

    public static String userId() {
        return require().userId();
    }

    public static String userType() {
        return require().userType();
    }
}
