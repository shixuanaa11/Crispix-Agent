package com.jd.genie.model.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 管理员-用户列表项（含用户信息 + 会员信息 + 邀请码）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserAdminVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    // ---------- 用户表 user ----------
    private String userId;
    private String phone;
    private String username;
    private String nickname;
    private String avatar;
    private String email;
    private Integer role;
    private Integer status;
    private LocalDateTime lastLoginTime;
    private String lastLoginIp;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;


    // ---------- 会员表 user_member ----------
    /**
     * 会员等级：null-非会员，1-普通会员，2-高级会员
     */
    private Integer memberLevel;
    /**
     * 会员到期时间，null 表示非会员或永久会员
     */
    private LocalDateTime memberExpireAt;
    /**
     * 激活时使用的邀请码，null 表示非会员
     */
    private String inviteCode;
}
