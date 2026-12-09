package cn.szenith.ai.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlatformLoginRequestDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String username;
    private String password;
    /** 浏览器设备号（游客用）：同一设备复用同一份数据，不同设备隔离 */
    private String deviceId;

}
