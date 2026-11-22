package com.jd.genie.agent.memory.llm;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 记忆模块统一 LLM 客户端。
 *
 * 特性：
 * - 按 {@link MemoryLlmTask} 选择模型（L1/L2/L3 可独立配置）
 * - 固定非流式调用（stream=false），适合结构化 JSON/Markdown 抽取
 * - 统一 temperature / timeout
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryLlmClient {

    private final GenieConfig genieConfig;

    private final com.jd.genie.agent.memory.llm.CleanContextRunner cleanContextRunner;

    /**
     * 创建默认任务对应的 LLM 实例。
     *
     * @return 以 {@link MemoryLlmTask#DEFAULT} 解析出的模型构建的 LLM
     * @deprecated 建议改用 {@link #createFor(MemoryLlmTask)}
     */
    public LLM createDefault() {
        return createFor(MemoryLlmTask.DEFAULT);
    }

    /**
     * 按记忆任务创建 LLM 实例。
     *
     * @param task 记忆任务类型，决定所用模型；为 {@code null} 时回退到 {@link MemoryLlmTask#DEFAULT}
     * @return 固定非流式、无 system prompt 的 LLM 实例，永不返回 {@code null}
     */
    public LLM createFor(MemoryLlmTask task) {
        String modelName = resolveModelName(task);
        return new LLM(modelName, "");
    }

    /**
     * 按显式模型名创建 LLM 实例。
     *
     * @param modelName 模型名；为 {@code null} 或空白时回退到空字符串
     * @return 固定非流式、无 system prompt 的 LLM 实例，永不返回 {@code null}
     */
    public LLM create(String modelName) {
        return new LLM(StringUtils.defaultString(modelName), "");
    }

    /**
     * 使用默认任务模型执行单次非流式问答。
     *
     * @param prompt 用户提示词，为 {@code null} 或空白时返回 {@code null}
     * @return 模型回复内容；调用失败或超时返回 {@code null}
     */
    public String ask(String prompt) {
        return ask(createFor(MemoryLlmTask.DEFAULT), prompt);
    }

    /**
     * 使用指定任务模型执行单次非流式问答（内部上下文）。
     *
     * @param task   记忆任务类型，当模型与上下文来源；为 {@code null} 时回退到 {@link MemoryLlmTask#DEFAULT}
     * @param prompt 用户提示词，为 {@code null} 或空白时返回 {@code null}
     * @return 模型回复内容；调用失败或超时返回 {@code null}
     */
    public String ask(MemoryLlmTask task, String prompt) {
        return ask(cleanContextRunner.create(task), createFor(task), prompt);
    }

    /**
     * 非流式单次问答；记忆抽取任务均走此路径。
     *
     * 内部调用使用 {@link CleanContextRunner} 提供的隔离 AgentContext（非 null），
     * 避免 {@code LLM.ask} 内部对 {@code context.getRequestId()} 解引用抛 NPE。
     *
     * @param llm    目标 LLM 实例，为 {@code null} 时返回 {@code null}
     * @param prompt 用户提示词，为 {@code null} 或空白时返回 {@code null}
     * @return 模型回复内容；调用失败或超时返回 {@code null}
     */
    public String ask(LLM llm, String prompt) {
        return ask(cleanContextRunner.create(), llm, prompt);
    }

    /**
     * 非流式单次问答，允许调用方传入自己的 context（如复用主 Agent 上下文做日志追踪）。
     * context 为 null 时回退到隔离的临时 context。
     *
     * @param context 调用方上下文，可为 {@code null}（此时回退到隔离临时上下文）
     * @param llm     目标 LLM 实例，为 {@code null} 时返回 {@code null}
     * @param prompt  用户提示词，为 {@code null} 或空白时返回 {@code null}
     * @return 模型回复内容；调用失败或超时返回 {@code null}
     */
    public String ask(AgentContext context, LLM llm, String prompt) {
        if (llm == null || StringUtils.isBlank(prompt)) {
            return null;
        }
        AgentContext ctx = context != null ? context : cleanContextRunner.create();
        double temperature = genieConfig.getMemoryPipelineLlmTemperature();
        int timeoutSeconds = genieConfig.getMemoryPipelineLlmTimeoutSeconds();
        try {
            Message userMsg = Message.userMessage(prompt, null);
            // stream=false：记忆任务需要完整 JSON/Markdown，不使用 SSE 流式
            CompletableFuture<LLM.OpenAIResponse> future = llm.ask(
                    ctx, List.of(userMsg), List.of(), false, temperature);
            LLM.OpenAIResponse response = future.get(timeoutSeconds, TimeUnit.SECONDS);
            return response != null ? response.getContent() : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("[MemoryLlmClient] ask interrupted task={}", llm.getModel());
            return null;
        } catch (Exception e) {
            log.warn("[MemoryLlmClient] ask failed model={}: {}", llm.getModel(), e.getMessage());
            return null;
        }
    }

    /**
     * 解析任务对应的模型名。
     *
     * <p>解析优先级：任务专属模型 → {@code pipeline.llm.default_model} → {@code summary.model_name} →
     * {@code react model}，命中即返回，均未配置时返回 react 模型名（可为空串）。
     *
     * @param task 记忆任务类型；为 {@code null} 时按 {@link MemoryLlmTask#DEFAULT} 处理
     * @return 解析出的模型名，永不返回 {@code null}
     */
    public String resolveModelName(MemoryLlmTask task) {
        String specific = switch (task != null ? task : MemoryLlmTask.DEFAULT) {
            case L1 -> genieConfig.getMemoryPipelineLlmL1Model();
            case L15 -> genieConfig.getMemoryPipelineLlmL15Model();
            case L2 -> genieConfig.getMemoryPipelineLlmL2Model();
            case L3 -> genieConfig.getMemoryPipelineLlmL3Model();
            case OFFLOAD -> genieConfig.getMemoryPipelineLlmOffloadModel();
            default -> null;
        };
        if (StringUtils.isNotBlank(specific)) {
            return specific.trim();
        }
        String defaultModel = genieConfig.getMemoryPipelineLlmDefaultModel();
        if (StringUtils.isNotBlank(defaultModel)) {
            return defaultModel.trim();
        }
        if (StringUtils.isNotBlank(genieConfig.getSummaryModelName())) {
            return genieConfig.getSummaryModelName().trim();
        }
        return StringUtils.defaultString(genieConfig.getReactModelName());
    }
}