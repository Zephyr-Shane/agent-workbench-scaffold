package cn.szenith.ai.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 平台预置账号
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlatformUserPO {

    private Long id;
    /** 登录名 */
    private String username;
    /** SHA-256(密码明文) 十六进制小写 */
    private String passwordHash;
    /** guest-游客 | official-正式账号 */
    private String userType;
    /** 显示名 */
    private String displayName;

}
