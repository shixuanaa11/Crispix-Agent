package com.jd.genie.agent.memory.llm.executor;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.memory.dto.TaskJudgment;
import com.jd.genie.agent.memory.llm.MemoryLlmClient;
import com.jd.genie.agent.memory.llm.MemoryLlmTask;
import com.jd.genie.agent.memory.llm.prompt.L15Prompt;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * L1.5 任务边界判定 LLM 执行器（对齐腾讯 {@code l15-prompt.ts} + normalizeJudgment）。
 *
 * <p>返回 {@code null} 表示 LLM 不可用/全字段 null（all-null → 视为无判定），
 * 由 {@code TaskBoundaryJudge} 做 failSafe。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class L15LlmExecutor {

    private final MemoryLlmClient memoryLlmClient;

    /**
     * 使用 L1.5 任务专属模型执行任务边界判定。
     *
     * @param recentMessages 最近对话消息原文，可为 {@code null} 或空白
     * @param currentMmd     当前挂载的任务图信息，可为 {@code null}
     * @param metas          历史可用任务图元信息列表，可为 {@code null}
     * @return 任务判定结果；LLM 不可用或输出全字段 null 时返回 {@code null}
     */
    public TaskJudgment judge(String recentMessages, L15Prompt.CurrentMmd currentMmd,
                              List<L15Prompt.MmdMeta> metas) {
        String prompt = L15Prompt.buildUserPrompt(recentMessages, currentMmd, metas);
        String content = memoryLlmClient.ask(MemoryLlmTask.L15, prompt);
        if (StringUtils.isBlank(content)) {
            return null;
        }
        return parse(content);
    }

    /**
     * 使用调用方传入的 LLM 实例执行任务边界判定。
     *
     * @param llm             目标 LLM 实例，为 {@code null} 时返回 {@code null}
     * @param recentMessages  最近对话消息原文，可为 {@code null} 或空白
     * @param currentMmd      当前挂载的任务图信息，可为 {@code null}
     * @param metas           历史可用任务图元信息列表，可为 {@code null}
     * @return 任务判定结果；LLM 不可用或输出全字段 null 时返回 {@code null}
     */
    public TaskJudgment judge(LLM llm, String recentMessages, L15Prompt.CurrentMmd currentMmd,
                              List<L15Prompt.MmdMeta> metas) {
        String prompt = L15Prompt.buildUserPrompt(recentMessages, currentMmd, metas);
        String content = memoryLlmClient.ask(llm, prompt);
        if (StringUtils.isBlank(content)) {
            return null;
        }
        return parse(content);
    }

    /**
     * 解析 LLM 输出的纯 JSON 五字段；任意外层数组/代码块包裹时剥壳重试。
     *
     * @param content LLM 原始输出，不能为 {@code null}
     * @return 任务判定结果；JSON 无法解析或三个布尔字段全为 null 时返回 {@code null}
     */
    private TaskJudgment parse(String content) {
        String cleaned = stripCodeFence(content.trim());
        JSONObject json = null;
        try {
            json = JSON.parseObject(cleaned);
        } catch (Exception e) {
            // 尝试剥掉可能的 ```json 包裹
            String inner = extractInnerJson(cleaned);
            if (inner != null) {
                try {
                    json = JSON.parseObject(inner);
                } catch (Exception ignored) {
                    // fall through
                }
            }
        }
        if (json == null) {
            log.debug("[L15LlmExecutor] 无法解析 JSON，原始内容: {}", StringUtils.abbreviate(content, 200));
            return null;
        }

        Boolean taskCompleted = json.getBoolean("taskCompleted");
        Boolean isLongTask = json.getBoolean("isLongTask");
        Boolean isContinuation = json.getBoolean("isContinuation");
        String continuationMmdFile = json.getString("continuationMmdFile");
        String newTaskLabel = json.getString("newTaskLabel");

        // 全 null → LLM 不可用，视为无判定（对齐 normalizeJudgment）
        if (taskCompleted == null && isContinuation == null && isLongTask == null) {
            return null;
        }
        // 空字符串转 null
        if (StringUtils.isBlank(continuationMmdFile)) {
            continuationMmdFile = null;
        }
        if (StringUtils.isBlank(newTaskLabel)) {
            newTaskLabel = null;
        }
        return TaskJudgment.builder()
                .taskCompleted(Boolean.TRUE.equals(taskCompleted))
                .isLongTask(Boolean.TRUE.equals(isLongTask))
                .isContinuation(Boolean.TRUE.equals(isContinuation))
                .continuationMmdFile(continuationMmdFile)
                .newTaskLabel(newTaskLabel)
                .build();
    }

    private String stripCodeFence(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        if (t.startsWith("```")) {
            int firstNl = t.indexOf('\n');
            if (firstNl >= 0) {
                t = t.substring(firstNl + 1);
            }
        }
        if (t.endsWith("```")) {
            t = t.substring(0, t.length() - 3);
        }
        return t.trim();
    }

    private String extractInnerJson(String s) {
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return s.substring(start, end + 1);
        }
        return null;
    }
}
