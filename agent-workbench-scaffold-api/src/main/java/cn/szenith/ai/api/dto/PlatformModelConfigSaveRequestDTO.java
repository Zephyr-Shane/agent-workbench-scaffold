package cn.szenith.ai.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlatformModelConfigSaveRequestDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 归属正式账号 username */
    private String userId;
    /** 全量模型配置列表（整体覆盖） */
    private List<PlatformModelConfigDTO> configs;

}
