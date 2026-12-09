package cn.szenith.ai.trigger.security;

import cn.szenith.ai.domain.platform.tenant.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 将已认证用户的 workspace 写入 {@link TenantContext}，请求结束后清理。
 *
 * <p>必须挂在 {@link JwtAuthenticationFilter} 之后，保证 {@link AuthContext} 已就绪。</p>
 */
public class TenantContextFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            AuthUser user = AuthContext.current();
            if (user != null) {
                TenantContext.set(user.workspaceId());
            }
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }
}
