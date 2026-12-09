package cn.szenith.ai.domain.agent.service.security;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;

/**
 * 自定义模型地址安全校验。
 *
 * <p>规则见 {@code docs/dev-ops/security-runbook.md} 第 6 节：</p>
 * <ul>
 *   <li>只允许 https</li>
 *   <li>拒绝私网、回环、link-local、CGNAT、IPv6 ULA</li>
 *   <li>拒绝 userInfo、非常规端口</li>
 *   <li>completionsPath 只允许相对路径</li>
 * </ul>
 *
 * <p>注意：本类会在校验时做 DNS 解析，属于阻塞调用。当前用于低频的模型配置入口，
 * 后续接入统一 egress proxy 后可替换为连接级校验（防 DNS rebinding）。</p>
 */
public final class SafeUrlValidator {

    private static final Set<Integer> ALLOWED_PORTS = Set.of(443);

    private SafeUrlValidator() {
    }

    /**
     * 严格模式：只允许 https + 公网地址。
     */
    public static URI validateBaseUrl(String raw) {
        return validateBaseUrl(raw, null);
    }

    /**
     * 校验用户提供的 baseUrl。
     *
     * @param policy 自定义模型策略；为 null 时使用严格模式
     * @return 规范化后的 URI；入参为空时返回 null
     * @throws IllegalArgumentException 校验失败
     */
    public static URI validateBaseUrl(String raw, CustomModelUrlPolicy policy) {
        if (raw == null || raw.isBlank()) {
            return null;
        }

        URI uri;
        try {
            uri = URI.create(raw.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("非法的模型地址：" + raw, e);
        }

        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException("模型地址不允许包含用户信息：" + raw);
        }

        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new IllegalArgumentException("模型地址缺少协议：" + raw);
        }
        String normalizedScheme = scheme.toLowerCase(Locale.ROOT);
        boolean https = "https".equals(normalizedScheme);
        boolean http = "http".equals(normalizedScheme);

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("模型地址缺少主机名：" + raw);
        }

        int port = uri.getPort() == -1 ? (https ? 443 : 80) : uri.getPort();
        boolean explicitlyAllowed = policy != null && policy.isExplicitlyAllowed(host, port);

        if (!https) {
            if (!http) {
                throw new IllegalArgumentException("模型地址只允许 http/https：" + raw);
            }
            if (!explicitlyAllowed || !policy.isAllowHttp()) {
                throw new IllegalArgumentException("模型地址只允许 https；如需使用 http 请配置显式白名单：" + raw);
            }
        }

        // 白名单主机跳过端口与私网限制，方便本地自托管模型
        if (!explicitlyAllowed) {
            if (!ALLOWED_PORTS.contains(port)) {
                throw new IllegalArgumentException("模型地址端口不允许：" + port);
            }

            InetAddress[] addresses;
            try {
                addresses = InetAddress.getAllByName(host);
            } catch (UnknownHostException e) {
                throw new IllegalArgumentException("模型地址无法解析：" + host, e);
            }

            for (InetAddress address : addresses) {
                if (isForbidden(address)) {
                    throw new IllegalArgumentException("模型地址指向内网/保留地址：" + address.getHostAddress());
                }
            }
        }

        return uri;
    }

    /**
     * 校验并规范化 completionsPath，只允许相对路径。
     */
    public static String normalizeCompletionsPath(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String path = raw.trim();
        if (path.contains("://") || path.contains("..") || path.contains("\r") || path.contains("\n")) {
            throw new IllegalArgumentException("非法的 completionsPath：" + raw);
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return path;
    }

    static boolean isForbidden(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();

        // IPv4 CGNAT 100.64.0.0/10
        if (bytes.length == 4) {
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            return first == 100 && second >= 64 && second <= 127;
        }

        // IPv6 Unique Local Address fc00::/7
        if (bytes.length == 16) {
            int first = bytes[0] & 0xFF;
            return (first & 0xFE) == 0xFC;
        }

        return false;
    }
}
