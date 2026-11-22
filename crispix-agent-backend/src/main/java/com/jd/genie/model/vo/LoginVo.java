package com.jd.genie.model.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 登录返回VO
 */
@Data
public class LoginVo {
    /**
     * Access Token
     */
    private String accessToken;
    
    /**
     * Refresh Token
     */
    private String refreshToken;
    
    /**
     * 用户ID
     */
    private String userId;
    
    /**
     * 手机号
     */
    private String phone;
    
    /**
     * 昵称
     */
    private String nickname;
    
    /**
     * 角色编码：0-普通用户，1-管理员
     */
    private Integer role;
    
    /**
     * 角色名称
     */
    private String roleName;
    
    /**
     * 是否是管理员
     */
    private Boolean isAdmin;
    
    /**
     * 会员等级：0-非会员，1-普通会员，2-高级会员
     */
    private Integer memberLevel;
    
    /**
     * 会员等级名称
     */
    private String memberLevelName;
    
    /**
     * 是否是会员
     */
    private Boolean isMember;

    /**
     * 会员到期时间（非会员或永久会员为 null，序列化为 ISO-8601 字符串）
     */
    private LocalDateTime memberExpireAt;
    
    // TODO: 会员调用次数统计（待会员表实现后添加）
    // private Long agentTotalCalls;
    // private Long agentRemainingCalls;
    // private Long toolTotalCalls;
    // private Long toolRemainingCalls;
}

