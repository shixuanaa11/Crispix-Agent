package com.jd.genie.service;

/**
 * 短信验证码服务接口
 */
public interface SmsCodeService {
    
    /**
     * 发送短信验证码（需要先通过图形验证码校验）
     * @param phone 手机号
     * @param captchaId 图形验证码ID
     * @param captchaCode 图形验证码
     */
    void sendSmsCode(String phone, String captchaId, String captchaCode);
    
    /**
     * 验证短信验证码（登录时使用）
     * @param phone 手机号
     * @param code 验证码
     * @return true-验证通过，false-验证失败
     */
    boolean verifyCode(String phone, String code);
}
