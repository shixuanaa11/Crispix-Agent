package com.jd.genie.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 统一鉴权与版本模式配置（单一真源）
 *
 * <ul>
 *   <li>{@code commercial}：商业版模式，强制执行 JWT 登录、短信认证与会员权限校验（默认，保证生产安全）</li>
 *   <li>{@code opensource}：开源版模式，免登录、免会员校验，自动注入默认开源体验用户</li>
 * </ul>
 */
@Data
@Component
@ConfigurationProperties(prefix = "crispix.auth")
public class AuthProperties {

    /**
     * 鉴权模式：commercial（商业版）| opensource（开源版）
     */
    private String mode = "commercial";

    /**
     * 兼容旧配置开关；仅当 mode 未显式设为 opensource 且 enabled=false 时生效
     */
    private Boolean enabled;

    /**
     * 开源版免登录模式下注入的默认用户 ID
     */
    private String opensourceUserId = "demo-user";

    /**
     * 当前是否需要执行登录与会员鉴权（商业版返回 true，开源版返回 false）
     */
    public boolean isAuthRequired() {
        if ("opensource".equalsIgnoreCase(mode)) {
            return false;
        }
        if ("commercial".equalsIgnoreCase(mode)) {
            return enabled == null || enabled;
        }
        return enabled == null || enabled;
    }

    /**
     * 是否为开源免鉴权模式
     */
    public boolean isOpensource() {
        return !isAuthRequired();
    }
}
