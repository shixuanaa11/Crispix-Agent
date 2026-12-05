package com.jd.genie.service.impl;

import cn.hutool.captcha.CaptchaUtil;
import cn.hutool.captcha.LineCaptcha;
import cn.hutool.captcha.generator.RandomGenerator;
import cn.hutool.core.util.IdUtil;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.model.vo.CaptchaVo;
import com.jd.genie.service.CaptchaService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Base64;
import java.util.concurrent.TimeUnit;

/**
 * 图形验证码服务实现
 */
@Slf4j
@Service
public class CaptchaServiceImpl implements CaptchaService {
    
    @Autowired
    private RedisTemplate<String, String> redisTemplate;
    
    private static final String CAPTCHA_PREFIX = "captcha:";
    private static final int CAPTCHA_EXPIRE_MINUTES = 5; // 验证码5分钟过期
    private static final int CODE_LENGTH = 4; // 验证码长度（4位）
    private static final int WIDTH = 120; // 图片宽度
    private static final int HEIGHT = 40; // 图片高度
    
    @Override
    public CaptchaVo generateCaptcha() {
        // 1. 生成验证码ID
        String captchaId = IdUtil.fastSimpleUUID();
        
        // 2. 创建验证码生成器（4位数字+字母）
        RandomGenerator randomGenerator = new RandomGenerator(
            "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ", 
            CODE_LENGTH);
        
        // 3. 创建线段干扰的验证码
        LineCaptcha lineCaptcha = CaptchaUtil.createLineCaptcha(WIDTH, HEIGHT);
        lineCaptcha.setGenerator(randomGenerator);
        lineCaptcha.createCode(); // 生成验证码
        
        String code = lineCaptcha.getCode();
        
        // 4. 存储验证码到Redis（5分钟过期）
        String redisKey = CAPTCHA_PREFIX + captchaId;
        redisTemplate.opsForValue().set(redisKey, code.toLowerCase(), 
            CAPTCHA_EXPIRE_MINUTES, TimeUnit.MINUTES);
        
        // 5. 将图片转换为Base64
        String imageBase64 = imageToBase64(lineCaptcha.getImageBytes());
        
        log.info("生成图形验证码: captchaId={}, code={}", captchaId, code);
        
        return new CaptchaVo(captchaId, "data:image/png;base64," + imageBase64);
    }
    
    @Override
    public boolean verifyCaptcha(String captchaId, String code) {
        if (captchaId == null || code == null) {
            return false;
        }
        
        String redisKey = CAPTCHA_PREFIX + captchaId;
        String storedCode = redisTemplate.opsForValue().get(redisKey);
        
        if (storedCode == null) {
            log.warn("验证码已过期或不存在: captchaId={}", captchaId);
            return false;
        }
        
        // 验证码不区分大小写
        boolean valid = storedCode.equalsIgnoreCase(code.trim());
        
        // 验证后立即删除（一次性使用）
        if (valid) {
            redisTemplate.delete(redisKey);
            log.info("图形验证码验证成功: captchaId={}", captchaId);
        } else {
            log.warn("图形验证码验证失败: captchaId={}, input={}, stored={}", 
                captchaId, code, storedCode);
        }
        
        return valid;
    }
    
    /**
     * 将图片字节数组转换为Base64
     */
    private String imageToBase64(byte[] imageBytes) {
        try {
            return Base64.getEncoder().encodeToString(imageBytes);
        } catch (Exception e) {
            log.error("图片Base64转换失败", e);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "验证码生成失败");
        }
    }
}

