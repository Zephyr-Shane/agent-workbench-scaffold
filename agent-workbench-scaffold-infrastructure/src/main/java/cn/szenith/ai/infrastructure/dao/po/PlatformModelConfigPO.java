package cn.szenith.ai.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 正式账号自定义模型配置
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlatformModelConfigPO {

    private Long id;
    /** 归属正式账号 username */
    private String userId;
    /** 前端自定义模型 id */
    private String configKey;
    /** 模型显示名 */
    private String name;
    private String baseUrl;
    private String apiKey;
    private String completionsPath;
    private String model;
    /** 1-启用 0-停用 */
    private Integer enabled;
    /** 1-当前选中 0-未选中 */
    private Integer selected;

}
