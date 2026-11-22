package com.jd.genie.agent.dto;

import com.jd.genie.agent.llm.LLM;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class TaskSummaryResult {
    private String taskSummary;
    private List<File> files;
    /**
     * token 用量
     */
    private LLM.Usage usage;

}
