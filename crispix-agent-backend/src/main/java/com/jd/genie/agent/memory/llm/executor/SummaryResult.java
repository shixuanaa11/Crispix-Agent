package com.jd.genie.agent.memory.llm.executor;

import lombok.Builder;
import lombok.Data;

/**
 * 工具结果 offload 摘要 LLM 解析结果。
 *
 * @author axuan
 * @since 1.0.0
 */
@Data
@Builder
public class SummaryResult {
    /** 工具结果的单句摘要，可为 {@code null} */
    private String summary;
    /** 摘要评分，取值 1-10，越大越有价值；为 {@code null} 表示未评分 */
    private Integer score;
}
