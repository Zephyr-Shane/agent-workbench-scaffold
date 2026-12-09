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
public class PlatformLoginResponseDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 会话归属用户标识：游客为固定 guest，正式账号为 username */
    private String user;
    /** guest-游客 | official-正式账号 */
    private String userType;
    /** 显示名 */
    private String displayName;

}
