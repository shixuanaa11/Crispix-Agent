package com.jd.genie.agent.memory.llm.prompt;

/**
 * 工具结果 offload 摘要 LLM prompt 模板。
 *
 * @author axuan
 * @since 1.0.0
 */
public final class OffloadSummarizationPrompts {

    private OffloadSummarizationPrompts() {
    }

    /**
     * 构建工具结果摘要提示词。
     *
     * @param toolName         被 offload 的工具名，可为 {@code null}
     * @param truncatedResult  工具执行结果（已截断），可为 {@code null}
     * @return 组装好的用户提示词，永不返回 {@code null}
     */
    public static String build(String toolName, String truncatedResult) {
        return "你是一个工具结果摘要器。用一句话（50字以内）总结以下工具执行结果，以 JSON 格式返回。\n" +
                "输出格式：{\"summary\": \"一句话摘要\", \"score\": 1-10}\n\n" +
                "工具名：" + toolName + "\n" +
                "执行结果：\n" + truncatedResult;
    }
}
