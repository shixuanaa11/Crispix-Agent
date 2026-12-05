package com.jd.genie.agent.llm;

import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.config.GenieConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;

import java.util.Objects;


/**
 * 配置工具类
 */
@Slf4j
public class Config {
    /**
     * 获取 LLM 配置
     */
    public static LLMSettings getLLMConfig(String modelName) {
        ApplicationContext applicationContext = SpringContextHolder.getApplicationContext();
        GenieConfig genieConfig = applicationContext.getBean(GenieConfig.class);
        if (Objects.nonNull(genieConfig.getLlmSettingsMap())) {
            LLMSettings result = genieConfig.getLlmSettingsMap().get(modelName);
            boolean hasKey = result != null;
            if (!hasKey) {
                result = getDefaultConfig(applicationContext.getEnvironment());
            }
            // 【调试】打印配置查找结果
            log.info("【Config查找】modelName: {}, 在settingsMap中存在: {}, 返回的model: {}", 
                    modelName, hasKey, result.getModel());
            return result;
        }
        log.info("【Config查找】settingsMap为空，使用默认配置");
        return getDefaultConfig(applicationContext.getEnvironment());
    }

    /**
     * 加载默认 LLM 配置（从 Spring Environment 读取，兼容 fat jar 与外部配置文件）
     */
    private static LLMSettings getDefaultConfig(Environment env) {
        return LLMSettings.builder()
                .model(env.getProperty("llm.default.model", "gpt-4o-0806"))
                .maxTokens(Integer.parseInt(env.getProperty("llm.default.max_tokens", "16384")))
                .temperature(Double.parseDouble(env.getProperty("llm.default.temperature", "0")))
                .baseUrl(env.getProperty("llm.default.base_url", ""))
                .interfaceUrl(env.getProperty("llm.default.interface_url", "/v1/chat/completions"))
                .functionCallType(env.getProperty("llm.default.function_call_type", "function_call"))
                .apiKey(env.getProperty("llm.default.apikey", ""))
                .maxInputTokens(Integer.parseInt(env.getProperty("llm.default.max_input_tokens", "100000")))
                .build();
    }
}