package cn.szenith.ai.domain.agent.service.security;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 自定义模型地址策略。
 *
 * <p>默认严格模式：只允许 https + 公网地址。
 * 自托管场景可通过配置显式放开：</p>
 *
 * <pre>
 * ai:
 *   security:
 *     custom-model:
 *       allow-http: true
 *       allowed-hosts:
 *         - 127.0.0.1
 *         - localhost
 *         - 192.168.1.10:11434
 * </pre>
 *
 * <p>白名单内的主机绕过「私网限制 / 端口限制 / http 限制」，但仍拒绝 userInfo。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "ai.security.custom-model")
public class CustomModelUrlPolicy {

    /** 是否允许白名单主机使用 http */
    private boolean allowHttp = false;

    /** 显式允许的主机或 host:port */
    private List<String> allowedHosts = new ArrayList<>();

    public boolean isExplicitlyAllowed(String host, int port) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String normalized = normalize(host);
        for (String entry : allowedHosts) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            String candidate = entry.trim().toLowerCase(Locale.ROOT);
            if (candidate.equals(normalized) || candidate.equals(normalized + ":" + port)) {
                return true;
            }
        }
        return false;
    }

    private String normalize(String host) {
        String value = host.toLowerCase(Locale.ROOT);
        if (value.startsWith("[") && value.endsWith("]")) {
            value = value.substring(1, value.length() - 1);
        }
        return value;
    }
}
