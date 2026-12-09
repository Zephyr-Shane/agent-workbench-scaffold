package cn.szenith.ai.domain.platform.tenant;

/**
 * 当前请求的租户上下文。
 *
 * <p>由触发器层在完成鉴权后写入，Repository 实现会校验入参 workspaceId
 * 与上下文一致，避免业务代码漏传/错传导致跨租户访问。</p>
 */
public final class TenantContext {

    private static final ThreadLocal<String> HOLDER = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void set(String workspaceId) {
        HOLDER.set(workspaceId);
    }

    public static String get() {
        return HOLDER.get();
    }

    public static String require() {
        String workspaceId = HOLDER.get();
        if (workspaceId == null || workspaceId.isBlank()) {
            throw new IllegalStateException("缺少租户上下文");
        }
        return workspaceId;
    }

    /**
     * 校验业务入参没有越过当前租户；未设置上下文时（单元测试）直接放行。
     */
    public static void verify(String workspaceId) {
        String current = HOLDER.get();
        if (current != null && !current.equals(workspaceId)) {
            throw new SecurityException("跨租户访问被拒绝");
        }
    }

    public static void clear() {
        HOLDER.remove();
    }
}
