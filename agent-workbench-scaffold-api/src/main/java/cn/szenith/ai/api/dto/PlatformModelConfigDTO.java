package cn.szenith.ai.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 自定义模型配置（仅正式账号落库；游客仅存浏览器 localStorage）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlatformModelConfigDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 归属正式账号 username（删除接口使用） */
    private String userId;
    /** 前端自定义模型 id */
    private String configKey;
    private String name;
    private String baseUrl;
    private String apiKey;
    private String completionsPath;
    private String model;
    private Boolean enabled;
    private Boolean selected;

}
