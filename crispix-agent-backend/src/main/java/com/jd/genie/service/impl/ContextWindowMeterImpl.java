package com.jd.genie.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.agent.BaseAgent;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.llm.TokenCounter;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.tool.ToolCollection;
import com.jd.genie.data.entity.ConversationContextMetric;
import com.jd.genie.data.mapper.ConversationContextMetricMapper;
import com.jd.genie.data.mapper.ConversationMapper;
import com.jd.genie.model.dto.ContextBreakdown;
import com.jd.genie.service.ContextWindowMeter;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 上下文窗口计量器（v2 双层指标）。
 */
@Slf4j
@Service
public class ContextWindowMeterImpl implements ContextWindowMeter {

    private static final int DEFAULT_MAX_INPUT = 128_000;
    private static final double DB_WRITE_MIN_DELTA = 0.5;
    private static final int MAX_TRACKED_ENTRIES = 2000;

    private final ObjectMapper objectMapper;
    private final ConversationContextMetricMapper metricMapper;
    @Autowired(required = false)
    private ConversationMapper conversationMapper;
    private final TokenCounter fallbackTokenCounter = new TokenCounter();
    private final Map<String, Double> lastWrittenPercent = newBoundedLruMap();
    /** conversationId -> 峰值 contextUsagePercent（有界 LRU，防长期运行 OOM） */
    private final Map<String, Double> peakContextPercent = newBoundedLruMap();
    /** conversationId -> 峰值 promptTokens（有界 LRU，防长期运行 OOM） */
    private final Map<String, Integer> peakPromptTokens = newBoundedLruMap();

    private static <V> Map<String, V> newBoundedLruMap() {
        return java.util.Collections.synchronizedMap(new LinkedHashMap<String, V>(128, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
                return size() > MAX_TRACKED_ENTRIES;
            }
        });
    }

    @Autowired
    public ContextWindowMeterImpl(ObjectMapper objectMapper, ConversationContextMetricMapper metricMapper) {
        this.objectMapper = objectMapper;
        this.metricMapper = metricMapper;
    }

    @Override
    public ContextBreakdown measureAndReport(BaseAgent agent, String filesText, String skillsText) {
        if (agent == null) {
            return null;
        }
        try {
            ContextBreakdown bd = measure(agent, filesText, skillsText);

            String conversationId = agent.getContext() != null ? agent.getContext().getConversationId() : null;
            double currentCtxPercent = bd.getContextUsagePercent();
            double peak = currentCtxPercent;
            int peakTokens = bd.getPromptTokens();
            if (StringUtils.isNotBlank(conversationId)) {
                peak = Math.max(peakContextPercent.getOrDefault(conversationId, 0.0), currentCtxPercent);
                peakContextPercent.put(conversationId, peak);
                if (peak <= currentCtxPercent) {
                    peakTokens = bd.getPromptTokens();
                } else {
                    peakTokens = peakPromptTokens.getOrDefault(conversationId, bd.getPromptTokens());
                }
                peakPromptTokens.put(conversationId,
                        Math.max(peakPromptTokens.getOrDefault(conversationId, 0), bd.getPromptTokens()));
            }
            bd.setPeakContextUsagePercent(peak);
            bd.setPeakPromptTokens(peakTokens);
            bd.setPeakUsagePercent(peak);
            bd.setPeakTotalTokens(peakTokens);

            report(agent, bd);
            return bd;
        } catch (Exception e) {
            log.debug("[ContextWindowMeter] measure skipped: {}", e.getMessage());
            return null;
        }
    }

    private ContextBreakdown measure(BaseAgent agent, String filesText, String skillsText) {
        LLM llm = agent.getLlm();

        int modelWindow;
        if (llm != null && llm.getContextWindowTokens() > 0) {
            modelWindow = llm.getContextWindowTokens();
        } else if (llm != null && llm.getMaxInputTokens() != null && llm.getMaxInputTokens() > 0) {
            modelWindow = llm.getMaxInputTokens();
        } else {
            modelWindow = DEFAULT_MAX_INPUT;
        }

        double budgetRatio = (llm != null && llm.getRuntimeBudgetRatio() > 0)
                ? llm.getRuntimeBudgetRatio() : 1.0;
        int runtimeBudget = Math.max(1, (int) (modelWindow * budgetRatio));

        TokenCounter tc = (llm != null && llm.getTokenCounter() != null)
                ? llm.getTokenCounter() : fallbackTokenCounter;

        int sysTotal = tc.countText(StringUtils.defaultString(agent.getSystemPrompt()));
        int filesTokens = StringUtils.isBlank(filesText) ? 0 : tc.countText(filesText);
        int skillTokens = StringUtils.isBlank(skillsText) ? 0 : tc.countText(skillsText);
        int v5SystemMemoryTokens = resolveV5SystemInjectionTokens(agent, tc);
        int v5UserMemoryTokens = resolveV5UserInjectionTokens(agent, tc);
        int memoryTokens = v5SystemMemoryTokens + v5UserMemoryTokens;
        int toolSchemaTokens = estimateToolsTokens(agent.getAvailableTools(), tc);
        // Static SystemPrompt 仅包含 systemBase + skill + v5SystemMemory（files 已移至末尾 Ephemeral 尾注），
        // 严格保证 6 个分量互斥，总和与 promptTokens 完全一致（占比和恒等于 100%）。
        int systemBaseTokens = Math.max(0, sysTotal - skillTokens - v5SystemMemoryTokens);

        List<Message> messages = agent.getMemory() != null ? agent.getMemory().getMessages() : null;
        int historyTokens = tc.countMessages(messages);

        int promptTokens = systemBaseTokens + toolSchemaTokens + filesTokens + skillTokens + memoryTokens + historyTokens;
        if (promptTokens <= 0) {
            promptTokens = 1;
        }

        double contextUsagePercent = round2(Math.min((double) promptTokens / modelWindow * 100.0, 100.0));
        double runtimeUsage = round3((double) promptTokens / runtimeBudget);
        double runtimeUsagePercent = round2(runtimeUsage * 100.0);

        List<ContextBreakdown.Component> comps = new ArrayList<>();
        comps.add(comp("systemBase", "系统提示", systemBaseTokens, promptTokens));
        comps.add(comp("tools", "工具定义", toolSchemaTokens, promptTokens));
        comps.add(comp("files", "文件清单", filesTokens, promptTokens));
        comps.add(comp("skill", "技能", skillTokens, promptTokens));
        comps.add(comp("memory", "上下文记忆", memoryTokens, promptTokens));
        comps.add(comp("history", "对话历史", historyTokens, promptTokens));

        return ContextBreakdown.builder()
                .modelWindow(modelWindow)
                .promptTokens(promptTokens)
                .contextUsagePercent(contextUsagePercent)
                .runtimeBudget(runtimeBudget)
                .runtimeUsage(runtimeUsage)
                .runtimeUsagePercent(runtimeUsagePercent)
                .components(comps)
                .maxInputTokens(modelWindow)
                .effectiveMaxTokens(runtimeBudget)
                .totalTokens(promptTokens)
                .ratio(runtimeUsage)
                .usagePercent(contextUsagePercent)
                .build();
    }

    private ContextBreakdown.Component comp(String name, String label, int tokens, int total) {
        double percent = round2(((double) tokens / total) * 100.0);
        return ContextBreakdown.Component.builder()
                .name(name).label(label).tokens(tokens).percent(percent).build();
    }

    @SuppressWarnings("unchecked")
    private void report(BaseAgent agent, ContextBreakdown bd) {
        AgentContext ctx = agent.getContext();
        if (ctx == null || bd == null) {
            return;
        }
        try {
            if (ctx.getPrinter() != null) {
                Map<String, Object> payload = objectMapper.convertValue(bd, LinkedHashMap.class);
                ctx.getPrinter().send(null, "context_usage", payload, null, false, null);
            }
        } catch (Exception e) {
            log.debug("[ContextWindowMeter] SSE 发送失败: {}", e.getMessage());
        }
        String conversationId = ctx.getConversationId();
        if (StringUtils.isNotBlank(conversationId) && shouldWrite(conversationId, bd.getContextUsagePercent())) {
            persistMetric(agent, ctx, bd);
        }
    }

    private boolean shouldWrite(String conversationId, double percent) {
        Double last = lastWrittenPercent.get(conversationId);
        if (last != null && Math.abs(last - percent) < DB_WRITE_MIN_DELTA) {
            return false;
        }
        lastWrittenPercent.put(conversationId, percent);
        return true;
    }

    private void persistMetric(BaseAgent agent, AgentContext ctx, ContextBreakdown bd) {
        try {
            Map<String, Integer> tokenByName = new HashMap<>();
            if (bd.getComponents() != null) {
                for (ContextBreakdown.Component c : bd.getComponents()) {
                    tokenByName.put(c.getName(), c.getTokens());
                }
            }
            BigDecimal usagePct = BigDecimal.valueOf(Math.min(bd.getContextUsagePercent(), 100.0))
                    .setScale(2, RoundingMode.HALF_UP);
            LocalDateTime now = LocalDateTime.now();
            ConversationContextMetric metric = ConversationContextMetric.builder()
                    .conversationId(ctx.getConversationId())
                    .requestId(ctx.getRequestId())
                    .sessionId(ctx.getSessionId())
                    .agentName(agent.getName())
                    .step(agent.getCurrentStep())
                    .maxInputTokens(bd.getModelWindow())
                    .effectiveMaxTokens(bd.getRuntimeBudget())
                    .totalTokens(bd.getPromptTokens())
                    .ratio(BigDecimal.valueOf(bd.getRuntimeUsage()).setScale(3, RoundingMode.HALF_UP))
                    .usagePercent(usagePct)
                    .systemBaseTokens(tokenByName.getOrDefault("systemBase", 0))
                    .toolTokens(tokenByName.getOrDefault("tools", 0))
                    .filesTokens(tokenByName.getOrDefault("files", 0))
                    .skillTokens(tokenByName.getOrDefault("skill", 0))
                    .memoryTokens(tokenByName.getOrDefault("memory", 0))
                    .historyTokens(tokenByName.getOrDefault("history", 0))
                    .breakdownJson(objectMapper.writeValueAsString(bd))
                    .createdAt(now)
                    .build();
            metricMapper.insert(metric);
            if (conversationMapper != null && StringUtils.isNotBlank(ctx.getConversationId())) {
                conversationMapper.updateContextUsagePercent(ctx.getConversationId(), usagePct, now);
            }
        } catch (Exception e) {
            log.warn("[ContextWindowMeter] 监控写库失败: {}", e.getMessage());
        }
    }

    private int estimateToolsTokens(ToolCollection tools, TokenCounter tc) {
        if (tools == null || tools.getToolMap() == null || tools.getToolMap().isEmpty()) {
            return 0;
        }
        try {
            StringBuilder sb = new StringBuilder();
            for (BaseTool t : tools.getToolMap().values()) {
                if (t == null) continue;
                sb.append(StringUtils.defaultString(t.getName()))
                  .append(StringUtils.defaultString(t.getDescription()));
                Map<String, Object> params = t.toParams();
                if (params != null) {
                    sb.append(objectMapper.writeValueAsString(params));
                }
            }
            return tc.countText(sb.toString());
        } catch (Exception e) {
            log.debug("[ContextWindowMeter] estimateToolsTokens 失败: {}", e.getMessage());
            return 0;
        }
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static int resolveV5SystemInjectionTokens(BaseAgent agent, TokenCounter tc) {
        if (agent == null || agent.getContext() == null || tc == null) {
            return 0;
        }
        String injectionText = agent.getContext().getMemoryInjectionSystemText();
        return StringUtils.isBlank(injectionText) ? 0 : tc.countText(injectionText);
    }

    private static int resolveV5UserInjectionTokens(BaseAgent agent, TokenCounter tc) {
        if (agent == null || agent.getContext() == null || tc == null) {
            return 0;
        }
        String injectionText = agent.getContext().getMemoryInjectionUserText();
        return StringUtils.isBlank(injectionText) ? 0 : tc.countText(injectionText);
    }
}
