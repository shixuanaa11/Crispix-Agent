package com.jd.genie.config;

import com.volcengine.vikingdb.runtime.core.ClientConfig;
import com.volcengine.vikingdb.runtime.core.auth.AuthWithAkSk;
import com.volcengine.vikingdb.runtime.enums.Scheme;
import com.volcengine.vikingdb.runtime.vector.service.VectorService;
import lombok.Data;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 火山引擎 VikingDB 客户端配置（对齐 {@link CosClientConfig} 范式）。
 *
 * <p>从 {@code autobots.autoagent.agent.memory.vector.vikingdb.*} 读取连接参数，
 * 提供数据面 {@link VectorService} 单例 Bean，供 {@code VikingDbManager} 注入使用。
 * 仅在 {@code memory.vector.provider=vikingdb} 时装配，保证 sqlite 本地模式不注入线上 SDK。
 *
 * @author axuan
 * @since 1.0.0
 */
@Configuration
@ConfigurationProperties(prefix = "autobots.autoagent.agent.memory.vector.vikingdb")
@Data
@ConditionalOnProperty(name = "autobots.autoagent.agent.memory.vector.provider",
        havingValue = "vikingdb", matchIfMissing = false)
public class VikingDbClientConfig {

    /** 地域（默认 cn-beijing）。 */
    private String region = "cn-beijing";

    /** Access Key。 */
    private String ak;

    /** Secret Key（注意不要泄露）。 */
    private String sk;

    /** 数据集名。 */
    private String collection = "crispix-memory";

    /** 数据面服务域名；为空时按 region 推导默认域名。 */
    private String endpoint = "";

    @Bean
    public VectorService vectorService() {
        String host = StringUtils.defaultIfBlank(endpoint,
                "api-vikingdb.vikingdb." + region + ".volces.com");
        try {
            return new VectorService(
                    Scheme.HTTPS,
                    host,
                    region,
                    new AuthWithAkSk(ak, sk),
                    ClientConfig.builder().build());
        } catch (Exception e) {
            throw new IllegalStateException("VikingDB VectorService 初始化失败: " + e.getMessage(), e);
        }
    }
}