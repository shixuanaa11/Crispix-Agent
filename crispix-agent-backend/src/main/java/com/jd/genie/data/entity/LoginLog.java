package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import java.io.Serializable;
import java.time.LocalDateTime;

import java.io.Serial;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 登录日志表 实体类。
 *
 * @author axuan
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("login_log")
public class LoginLog implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.Auto)
    private Long id;

    /**
     * 用户ID（登录失败时可能为空）
     */
    private String userId;

    /**
     * 登录手机号
     */
    private String phone;

    /**
     * 登录方式：1-手机号验证码，2-手机号密码
     */
    private Integer loginType;

    /**
     * 登录IP
     */
    private String loginIp;

    /**
     * 用户代理（浏览器信息）
     */
    private String userAgent;

    /**
     * 设备类型：PC、Mobile、Tablet
     */
    private String deviceType;

    /**
     * 浏览器
     */
    private String browser;

    /**
     * 操作系统
     */
    private String os;

    /**
     * 状态：0-失败，1-成功
     */
    private Integer status;

    /**
     * 失败原因
     */
    private String failReason;

    /**
     * 登录时间
     */
    private LocalDateTime loginTime;



}
