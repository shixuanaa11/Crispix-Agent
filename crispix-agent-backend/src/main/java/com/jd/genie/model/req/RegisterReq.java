package com.jd.genie.model.req;

import lombok.Data;

/**
 * 注册请求
 */
@Data
public class RegisterReq {
    /**
     * 手机号
     */
    private String phone;
    
    /**
     * 密码
     */
    private String password;
    
    /**
     * 图形验证码ID
     */
    private String captchaId;
    
    /**
     * 图形验证码
     */
    private String captchaCode;
}

