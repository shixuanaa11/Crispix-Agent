package com.jd.genie.service.impl;

import com.jd.genie.common.ErrorCode;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.manager.SmsManager;
import com.jd.genie.service.CaptchaService;
import com.jd.genie.service.SmsCodeService;
import com.jd.genie.util.RateLimitUtil;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Random;

/**
 * 短信验证码服务实现（增强版 - 增加图形验证码校验）
 */
@Slf4j
@Service
public class SmsCodeServiceImpl implements SmsCodeService {
    
    @Autowired
    private RedisTemplate<String, String> redisTemplate;
    
    @Autowired
    private RateLimitUtil rateLimitUtil;
    
    @Autowired
    private CaptchaService captchaService;

    @Autowired
    private SmsManager smsManager;

    private static final String SMS_CODE_PREFIX = "sms:code:";
    private static final String SMS_SEND_COUNT_PREFIX = "sms:count:";
    private static final int CODE_LENGTH = 6;
    private static final int CODE_EXPIRE_MINUTES = 5;
    private static final int MAX_SEND_PER_DAY = 10;
    
    @Override
    public void sendSmsCode(String phone, String captchaId, String captchaCode) {
        // 1. 验证手机号格式
        validatePhone(phone);
        
        // 2. 验证图形验证码（必须先通过图形验证码）
        if (!captchaService.verifyCaptcha(captchaId, captchaCode)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, 
                "图形验证码错误或已过期，请刷新后重试");
        }
        
        // 3. 检查发送频率（1分钟内只能发送1次）
        String rateLimitKey = "sms_send:" + phone;
        if (!rateLimitUtil.allowRequest(rateLimitKey, 1, 60)) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUEST, 
                "验证码发送过于频繁，请1分钟后再试");
        }
        
        // 4. 检查每日发送次数
        String dailyCountKey = SMS_SEND_COUNT_PREFIX + phone + ":" + getToday();
        String countStr = redisTemplate.opsForValue().get(dailyCountKey);
        int todayCount = countStr == null ? 0 : Integer.parseInt(countStr);
        
        if (todayCount >= MAX_SEND_PER_DAY) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUEST, 
                "今日验证码发送次数已达上限，请明天再试");
        }
        
        // 5. 生成短信验证码
        String code = generateCode();
        
        // 6. 存储验证码（5分钟过期）
        String codeKey = SMS_CODE_PREFIX + phone;
        redisTemplate.opsForValue().set(codeKey, code, 
            Duration.ofMinutes(CODE_EXPIRE_MINUTES));
        
        // 7. 更新每日发送计数（24小时过期）
        redisTemplate.opsForValue().increment(dailyCountKey);
        redisTemplate.expire(dailyCountKey, Duration.ofDays(1));
        
        // 8. 调用腾讯云短信发送
        try {
            smsManager.sendVerifyCode(phone, code);
        } catch (TencentCloudSDKException e) {
            log.error("验证码发送失败: phone={}, err={}", phone, e.getMessage(), e);
            redisTemplate.delete(codeKey);
            throw new BusinessException(ErrorCode.API_ERROR, "验证码发送失败，请稍后重试");
        }
    }
    
    @Override
    public boolean verifyCode(String phone, String code) {
        if (phone == null || code == null) {
            return false;
        }
        
        String codeKey = SMS_CODE_PREFIX + phone;
        String storedCode = redisTemplate.opsForValue().get(codeKey);
        
        if (storedCode == null) {
            log.warn("验证码已过期或不存在: phone={}", phone);
            return false;
        }
        
        // 验证码只能使用一次，验证后立即删除
        boolean valid = storedCode.equals(code);
        if (valid) {
            redisTemplate.delete(codeKey);
            log.info("验证码验证成功: phone={}", phone);
        } else {
            log.warn("验证码错误: phone={}, input={}, stored={}", phone, code, storedCode);
        }
        
        return valid;
    }
    
    /**
     * 生成6位随机验证码
     */
    private String generateCode() {
        Random random = new Random();
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(random.nextInt(10));
        }
        return code.toString();
    }
    
    /**
     * 验证手机号格式
     */
    private void validatePhone(String phone) {
        if (phone == null || !phone.matches("^1[3-9]\\d{9}$")) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "手机号格式不正确");
        }
    }
    
    /**
     * 获取今天的日期字符串（yyyyMMdd）
     */
    private String getToday() {
        return java.time.LocalDate.now().format(
            java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"));
    }
}

