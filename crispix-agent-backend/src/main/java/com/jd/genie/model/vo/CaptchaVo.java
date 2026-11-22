package com.jd.genie.model.vo;

import lombok.Data;

/**
 * 图形验证码VO
 */
@Data
public class CaptchaVo {
    /**
     * 验证码ID
     */
    private String captchaId;
    
    /**
     * Base64格式的图片
     */
    private String imageBase64;
    
    public CaptchaVo(String captchaId, String imageBase64) {
        this.captchaId = captchaId;
        this.imageBase64 = imageBase64;
    }
}

