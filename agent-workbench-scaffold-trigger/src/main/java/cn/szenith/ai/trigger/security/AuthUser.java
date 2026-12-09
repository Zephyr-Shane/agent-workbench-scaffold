package cn.szenith.ai.trigger.security;

import org.apache.commons.codec.digest.DigestUtils;

/**
 * 已认证用户上下文。
 *
 * <p>P1 阶段先以 {@code userId} 作为租户边界；P2 引入 workspace 表后，
 * 将 {@code workspaceId} 替换为真实租户 id，其它用法保持不变。对应 ADR-005。</p>
 *
 * @param userId      登录名；游客为 {@code guest_<deviceId>}（无设备号时退回 {@code guest}）
 * @param userType    guest / official
 * @param displayName 显示名
 * @param workspaceId 租户标识（由 userId 派生）
 */
public record AuthUser(String userId, String userType, String displayName, String workspaceId) {

    public static final String TYPE_GUEST = "guest";
    public static final String TYPE_OFFICIAL = "official";
    /** 游客归属前缀：每个浏览器设备一个独立桶，避免所有游客共用同一份数据 */
    public static final String GUEST_PREFIX = "guest_";
    /**
     * deviceId 归一化后的最大长度。
     *
     * <p>deviceId 由客户端上报，长度不受控。派生出的 {@code workspaceId}
     * 形如 {@code ws_guest_<deviceId>}（固定前缀 9 字符），而 {@code workspace_id}
     * 列是 VARCHAR(64)，因此 deviceId 必须限制在 55 以内。这里取 48 留出余量，
     * 超长时改用 SHA-256 摘要，既保证不撑爆列，也保持「同设备同桶」的稳定性。</p>
     */
    private static final int MAX_DEVICE_ID_LENGTH = 48;

    /** 兼容旧 token / 旧数据：没有设备号时退回共享 guest 桶 */
    public static AuthUser guest() {
        return new AuthUser("guest", TYPE_GUEST, "游客", "ws_guest");
    }

    /**
     * 设备级游客：同一浏览器（deviceId 稳定）复用同一份数据，
     * 不同设备天然隔离，避免「游客 A 看到游客 B 的会话」。
     */
    public static AuthUser guest(String deviceId) {
        String normalized = normalizeDeviceId(deviceId);
        if (normalized.isEmpty()) {
            return guest();
        }
        String userId = GUEST_PREFIX + normalized;
        return new AuthUser(userId, TYPE_GUEST, "游客", "ws_" + userId);
    }

    /**
     * 归一化客户端 deviceId：去空白、限制长度。
     *
     * <p>超长时退化为 SHA-256 十六进制摘要（64 字符）并截断到
     * {@link #MAX_DEVICE_ID_LENGTH}，避免写入时触发
     * {@code Data too long for column 'workspace_id'}。</p>
     */
    private static String normalizeDeviceId(String deviceId) {
        String normalized = deviceId == null ? "" : deviceId.trim();
        if (normalized.length() <= MAX_DEVICE_ID_LENGTH) {
            return normalized;
        }
        return DigestUtils.sha256Hex(normalized).substring(0, MAX_DEVICE_ID_LENGTH);
    }

    public static AuthUser official(String userId, String displayName) {
        return new AuthUser(userId, TYPE_OFFICIAL,
                displayName == null || displayName.isBlank() ? userId : displayName,
                "ws_" + userId);
    }

    public boolean isGuest() {
        return TYPE_GUEST.equals(userType);
    }
}
