package com.jd.genie.config;

import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.common.profile.HttpProfile;
import com.tencentcloudapi.sms.v20210111.SmsClient;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 腾讯云短信配置（对应 application.yml 中 sms.tencent）
 */
@Configuration
@ConfigurationProperties(prefix = "sms.tencent")
@Data
public class SmsTencentConfig {

    /**
     * 腾讯云 SecretId
     */
    private String secretId;

    /**
     * 腾讯云 SecretKey
     */
    private String secretKey;

    /**
     * 短信应用 ID（SdkAppId）
     */
    private String appId;

    /**
     * 短信签名内容
     */
    private String signName;

    /**
     * 短信模板 ID（验证码模板）
     */
    private String templateId;

    /**
     * 短信 API 地域，国内一般为 ap-guangzhou
     */
    private String region = "ap-guangzhou";

    @Bean
    public SmsClient smsClient() {
        Credential cred = new Credential(secretId, secretKey);
        HttpProfile httpProfile = new HttpProfile();
        httpProfile.setEndpoint("sms.tencentcloudapi.com");
        ClientProfile clientProfile = new ClientProfile();
        clientProfile.setHttpProfile(httpProfile);
        return new SmsClient(cred, region, clientProfile);
    }
}