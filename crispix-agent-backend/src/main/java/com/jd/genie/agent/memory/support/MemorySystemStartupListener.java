package com.jd.genie.agent.memory.support;

import com.jd.genie.agent.embedding.Config;
import com.jd.genie.agent.embedding.EmbeddingSettings;
import com.jd.genie.agent.memory.embedding.MemoryEmbeddingClient;
import com.jd.genie.config.AgentWorkspaceProperties;
import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 应用就绪后打印记忆系统模式声明。
 *
 * <p>便于启动日志中快速确认 memory.enabled / checkpoint / workspace 等关键开关。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemorySystemStartupListener {

    private final GenieConfig genieConfig;
    private final AgentWorkspaceProperties workspaceProperties;
    private final MemoryEmbeddingClient memoryEmbeddingClient;

    /**
     * 应用就绪监听：根据配置输出记忆系统运行模式。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        String mode = genieConfig.isMemoryEnabled()
                ? "MemoryPipeline(structured + short-term hydrate)"
                : "legacy(无 MemoryPipeline)";

        log.info("============================================================");
        log.info("[Memory] ★ 记忆系统启动声明 ★ mode={}", mode);
        log.info("[Memory]   memory.enabled          = {}", genieConfig.isMemoryEnabled());
        log.info("[Memory]   short_term.checkpoint   = {} (hydrate 唯一真源)", genieConfig.isShortTermCheckpointEnabled());
        if (genieConfig.isMemoryEnabled() && !genieConfig.isShortTermCheckpointEnabled()) {
            log.warn("[Memory] ⚠ memory.enabled=true 但 checkpoint 关闭 → hydrate 将跳过，跨轮对话无上下文");
        }
        log.info("[Memory]   short_term.legacy_fallback = {} (checkpoint miss 时回退产品表历史并自动回填)",
                genieConfig.isShortTermLegacyFallbackEnabled());
        if (genieConfig.isShortTermCheckpointEnabled() && genieConfig.isShortTermLegacyFallbackEnabled()) {
            log.info("[Memory]   → 观察日志 \"{}\" 若长期不再出现，说明存量会话均已回填，可关闭 legacy_fallback",
                    "legacy_fallback 命中");
        }
        log.info("[Memory]   workspace.mode          = {}", workspaceProperties.getMode());
        log.info("[Memory]   core.enabled            = {}", genieConfig.isMemoryCoreEnabled());
        log.info("[Memory]   vector.provider         = {}", genieConfig.getMemoryVectorProvider());
        if (genieConfig.isMemoryCoreEnabled() && "pgvector".equalsIgnoreCase(genieConfig.getMemoryVectorProvider())) {
            log.info("[Memory]   pgvector.url            = {}", blurJdbc(genieConfig.getMemoryVectorPgvectorUrl()));
            String modelKey = memoryEmbeddingClient.resolveModelKey();
            EmbeddingSettings embeddingSettings = Config.getEmbeddingConfig(modelKey);
            boolean keyConfigured = StringUtils.isNotBlank(embeddingSettings.getApiKey());
            log.info("[Memory]   embedding.settings_key  = {} resolved_model={} dim={} key={}",
                    modelKey,
                    embeddingSettings.getModel(),
                    embeddingSettings.getDimension(),
                    keyConfigured ? "已配置" : "未配置⚠");
            if (!keyConfigured) {
                log.warn("[Memory] ⚠ embedding apikey 为空 → 请在 embedding.settings.{}.apikey 配置",
                        modelKey);
            }
        }
        log.info("[Memory]   crispix_tool_url        = {}", genieConfig.getCrispixToolUrl());
        log.info("============================================================");
    }

    private static String blurJdbc(String url) {
        if (StringUtils.isBlank(url)) {
            return "(未配置)";
        }
        int at = url.indexOf("://");
        if (at < 0) {
            return url;
        }
        int slash = url.indexOf('/', at + 3);
        return slash < 0 ? url.substring(0, at + 3) + "***" : url.substring(0, at + 3) + "***" + url.substring(slash);
    }
}
