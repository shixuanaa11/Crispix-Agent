package com.jd.genie.agent.embedding;

import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.config.GenieConfig;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

import java.util.Objects;
import java.util.Properties;

/**
 * Embedding 配置工具类（对齐 {@link com.jd.genie.agent.llm.Config}）。
 */
@Slf4j
public class Config {

    private static final String DEFAULT_INTERFACE_URL = "/embeddings";
    private static final int DEFAULT_DIMENSION = 1024;
    private static final int DEFAULT_TIMEOUT_SECONDS = 30;

    /**
     * 按 settings 中的 key 获取 Embedding 配置。
     *
     * @param modelName embedding.settings 中的 key（如 doubao-embedding、text-embedding-v4）
     */
    public static EmbeddingSettings getEmbeddingConfig(String modelName) {
        ApplicationContext applicationContext = SpringContextHolder.getApplicationContext();
        GenieConfig genieConfig = applicationContext.getBean(GenieConfig.class);
        if (Objects.nonNull(genieConfig.getEmbeddingSettingsMap())) {
            EmbeddingSettings result = genieConfig.getEmbeddingSettingsMap().get(modelName);
            boolean hasKey = result != null;
            if (!hasKey) {
                result = getDefaultConfig(applicationContext.getEnvironment());
            }
            log.info("[EmbeddingConfig] modelName={} in settings={} resolvedModel={}",
                    modelName, hasKey, result.getModel());
            return normalize(result);
        }
        log.info("[EmbeddingConfig] settingsMap 为空，使用 embedding.default");
        return getDefaultConfig(applicationContext.getEnvironment());
    }

    private static EmbeddingSettings getDefaultConfig(org.springframework.core.env.Environment env) {
        return normalize(EmbeddingSettings.builder()
                .model(env.getProperty("embedding.default.model", "doubao-embedding"))
                .apiKey(env.getProperty("embedding.default.apikey", ""))
                .baseUrl(env.getProperty("embedding.default.base_url",
                        "https://ark.cn-beijing.volces.com/api/v3"))
                .interfaceUrl(env.getProperty("embedding.default.interface_url", DEFAULT_INTERFACE_URL))
                .dimension(parseInt(env.getProperty("embedding.default.dimension"), DEFAULT_DIMENSION))
                .timeoutSeconds(parseInt(env.getProperty("embedding.default.timeout_seconds"),
                        DEFAULT_TIMEOUT_SECONDS))
                .build());
    }

    private static EmbeddingSettings normalize(EmbeddingSettings settings) {
        if (settings.getDimension() <= 0) {
            settings.setDimension(DEFAULT_DIMENSION);
        }
        if (settings.getTimeoutSeconds() <= 0) {
            settings.setTimeoutSeconds(DEFAULT_TIMEOUT_SECONDS);
        }
        if (StringUtils.isBlank(settings.getInterfaceUrl())) {
            settings.setInterfaceUrl(DEFAULT_INTERFACE_URL);
        }
        if (StringUtils.isBlank(settings.getBaseUrl())) {
            settings.setBaseUrl("https://ark.cn-beijing.volces.com/api/v3");
        }
        return settings;
    }

    private static int parseInt(String value, int defaultValue) {
        if (StringUtils.isBlank(value)) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}
