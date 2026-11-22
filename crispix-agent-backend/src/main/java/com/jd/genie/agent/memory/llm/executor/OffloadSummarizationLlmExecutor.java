package com.jd.genie.agent.memory.llm.executor;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.memory.llm.MemoryLlmClient;
import com.jd.genie.agent.memory.llm.prompt.OffloadSummarizationPrompts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * 工具结果 offload 摘要 LLM 执行器。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OffloadSummarizationLlmExecutor {

    /** 送入 LLM 的工具结果最大长度，单位：字符，超出部分截断 */
    private static final int MAX_RESULT_CHARS = 4000;

    private final MemoryLlmClient memoryLlmClient;

    /**
     * 使用默认任务模型对工具结果生成摘要。
     *
     * @param toolName 被 offload 的工具名，可为 {@code null}
     * @param result   工具执行结果，为 {@code null} 或空白时返回 {@code null}
     * @return 摘要结果；结果为空或 LLM 不可用时返回 {@code null}
     */
    public SummaryResult execute(String toolName, String result) {
        return execute(memoryLlmClient.createDefault(), toolName, result);
    }

    /**
     * 使用调用方传入的 LLM 实例对工具结果生成摘要。
     *
     * @param llm      目标 LLM 实例
     * @param toolName 被 offload 的工具名，可为 {@code null}
     * @param result   工具执行结果，为 {@code null} 或空白时返回 {@code null}
     * @return 摘要结果；结果为空或 LLM 不可用时返回 {@code null}；JSON 解析失败时回退为原始内容，score 为 {@code null}
     */
    public SummaryResult execute(LLM llm, String toolName, String result) {
        if (StringUtils.isBlank(result)) {
            return null;
        }
        String truncated = result.length() > MAX_RESULT_CHARS
                ? result.substring(0, MAX_RESULT_CHARS) + "...(truncated)"
                : result;
        String content = memoryLlmClient.ask(llm, OffloadSummarizationPrompts.build(toolName, truncated));
        if (StringUtils.isBlank(content)) {
            return null;
        }
        try {
            JSONObject json = JSON.parseObject(content);
            return SummaryResult.builder()
                    .summary(json.getString("summary"))
                    .score(json.getInteger("score"))
                    .build();
        } catch (Exception e) {
            log.debug("[OffloadSummarizationLlmExecutor] JSON parse failed, use raw content");
            return SummaryResult.builder().summary(content).score(null).build();
        }
    }
}
