package cn.szenith.ai.domain.agent.service.chat;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 单次对话的自定义模型配置。
 *
 * <p>P1-11 起不再使用进程级静态 Map，配置写入 ADK Session state，
 * 由 {@code CustomConfigPlugin} 在模型调用前读取，避免跨用户/跨会话泄漏与内存堆积。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CustomApiConfig {

    /** ADK session state 中的 key */
    public static final String STATE_KEY = "platform_custom_api_config";

    private String baseUrl;
    private String apiKey;
    private String completionsPath;
    private String model;
    private boolean customModelSelected;

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("baseUrl", baseUrl);
        map.put("apiKey", apiKey);
        map.put("completionsPath", completionsPath);
        map.put("model", model);
        map.put("customModelSelected", customModelSelected);
        return map;
    }

    /**
     * 从 session state 还原；兼容内存对象与 JSON 反序列化后的 Map。
     */
    public static CustomApiConfig fromState(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof CustomApiConfig config) {
            return config;
        }
        if (raw instanceof Map<?, ?> map) {
            return CustomApiConfig.builder()
                    .baseUrl(asString(map.get("baseUrl")))
                    .apiKey(asString(map.get("apiKey")))
                    .completionsPath(asString(map.get("completionsPath")))
                    .model(asString(map.get("model")))
                    .customModelSelected(Boolean.TRUE.equals(map.get("customModelSelected")))
                    .build();
        }
        return null;
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
