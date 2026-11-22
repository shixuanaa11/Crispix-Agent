package com.jd.genie.service;

import com.jd.genie.model.vo.CaptchaVo;

/**
 * 图形验证码服务接口
 */
public interface CaptchaService {
    
    /**
     * 生成图形验证码
     * @return CaptchaVo 包含验证码ID和Base64图片
     */
    CaptchaVo generateCaptcha();
    
    /**
     * 验证图形验证码
     * @param captchaId 验证码ID
     * @param code 用户输入的验证码
     * @return true-验证通过，false-验证失败
     */
    boolean verifyCaptcha(String captchaId, String code);
}
