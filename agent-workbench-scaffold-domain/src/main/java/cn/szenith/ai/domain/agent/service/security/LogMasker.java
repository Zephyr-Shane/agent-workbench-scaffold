package cn.szenith.ai.domain.agent.service.security;

/**
 * 日志脱敏工具。
 *
 * <p>原则：密钥、Token、密码一律不打印任何片段，只打印是否存在的标记。</p>
 */
public final class LogMasker {

    private static final String PRESENT = "***";
    private static final String ABSENT = "(none)";

    private LogMasker() {
    }

    public static String maskSecret(String value) {
        return value == null || value.isBlank() ? ABSENT : PRESENT;
    }

    public static String maskAuthorization(String value) {
        if (value == null || value.isBlank()) {
            return ABSENT;
        }
        String trimmed = value.trim();
        if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return "Bearer " + PRESENT;
        }
        return PRESENT;
    }
}
