package com.jd.genie.manager;

import com.jd.genie.config.SmsTencentConfig;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.sms.v20210111.SmsClient;
import com.tencentcloudapi.sms.v20210111.models.SendSmsRequest;
import com.tencentcloudapi.sms.v20210111.models.SendSmsResponse;
import com.tencentcloudapi.sms.v20210111.models.SendStatus;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 腾讯云短信发送 Manager（封装 SDK 调用，参考 CosManager）
 */
@Slf4j
@Component
public class SmsManager {

    @Resource
    private SmsTencentConfig smsTencentConfig;

    @Resource
    private SmsClient smsClient;

    /** 验证码有效时间（分钟），与 SmsCodeServiceImpl 中 CODE_EXPIRE_MINUTES 一致 */
    private static final int EXPIRE_MINUTES = 5;

    /**
     * 发送短信验证码
     * 模板：Crispix AI，{1}为您的登录验证码，请于{2}分钟内填写，如非本人操作，请忽略本短信。
     *
     * @param phone 手机号（11 位，不含 +86）
     * @param code  验证码
     * @throws TencentCloudSDKException 腾讯云 API 异常
     */
    public void sendVerifyCode(String phone, String code) throws TencentCloudSDKException {
        SendSmsRequest req = new SendSmsRequest();
        req.setSmsSdkAppId(smsTencentConfig.getAppId());
        req.setSignName(smsTencentConfig.getSignName());
        req.setTemplateId(smsTencentConfig.getTemplateId());
        // 模板参数：{1}=验证码，{2}=有效分钟数
        req.setTemplateParamSet(new String[]{code, String.valueOf(EXPIRE_MINUTES)});
        // 手机号 E.164：+86 + 11 位
        req.setPhoneNumberSet(new String[]{"+86" + phone});
        SendSmsResponse resp = smsClient.SendSms(req);
        SendStatus[] statusSet = resp.getSendStatusSet();
        if (statusSet != null && statusSet.length > 0) {
            String sendStatus = statusSet[0].getCode();
            if (!"Ok".equalsIgnoreCase(sendStatus)) {
                String errMsg = statusSet[0].getMessage();
                log.warn("腾讯云短信发送非 Ok: phone={}, code={}, message={}", phone, sendStatus, errMsg);
                throw new TencentCloudSDKException("SmsSendFailed", "短信发送失败: " + errMsg);
            }
        }
        log.info("腾讯云短信验证码发送成功: phone={}", phone);
    }
}
