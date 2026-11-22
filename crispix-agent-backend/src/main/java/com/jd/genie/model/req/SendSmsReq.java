package com.jd.genie.model.req;

import lombok.Data;

/**
 * 发送短信请求
 */
@Data
public class SendSmsReq {
    /**
     * 手机号
     */
    private String phone;
    
    /**
     * 图形验证码ID
     */
    private String captchaId;
    
    /**
     * 图形验证码
     */
    private String captchaCode;
}

