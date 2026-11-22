package com.jd.genie.model.req;

import lombok.Data;

/**
 * 手机号验证码登录请求
 */
@Data
public class LoginByPhoneReq {
    /**
     * 手机号
     */
    private String phone;
    
    /**
     * 短信验证码
     */
    private String code;
}

