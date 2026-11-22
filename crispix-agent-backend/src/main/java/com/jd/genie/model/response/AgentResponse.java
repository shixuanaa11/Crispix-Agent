package com.jd.genie.model.response;

import com.jd.genie.agent.enums.ToolEventType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Assistant返回
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentResponse {
    private String requestId;
    private String messageId;
    private Boolean isFinal;
    private String messageType;
    private String digitalEmployee;
    private String messageTime;
    private String planThought;
    private Plan plan;
    private String task;
    private String taskSummary;
    private String toolThought;
    private ToolResult toolResult;
    private Map<String, Object> resultMap;
    private String result;
    private Boolean finish;
    private Map<String, String> ext;
    /**
     * 图片链接
     */
    private String imageUrl;

    /**
     * 本条 SSE 对应 LLM 调用的输入 token（上游 prompt_tokens），未上报为 null
     */
    private Integer inputTokens;
    /**
     * 本条 SSE 对应 LLM 调用的输出 token（上游 completion_tokens），未上报为 null
     */
    private Integer outputTokens;
    /**
     * 本条 SSE 对应 LLM 调用的总 token（上游 total_tokens），未上报为 null
     */
    private Integer totalTokens;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Plan {
        private String title;
        private List<String> stages;
        private List<String> steps;
        private List<String> stepStatus;
        private List<String> notes;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ToolResult {
        /**
         * 与 tool_status.callId 对齐，前端通过此字段将产物事件关联到状态卡片。
         * 由 ReactImplAgent 从 ToolCall.id 填入。
         */
        private String callId;
        private String toolName;
        /** 前端 UI 类型，与 BaseTool.getToolType() 对齐 */
        private String toolType;
        /** 用户友好展示名，与 BaseTool.getDisplayName() 对齐 */
        private String displayName;
        private Map<String, Object> toolParam;
        private String toolResult;
        /**
         * 工具输出的 SSE 子类型，用于持久化层区分工具产物种类。
         * 为 null 时表示普通工具结果，序列化为对应的 SSE 事件类型字符串。
         *
         * @see ToolEventType
         */
        private ToolEventType subType;

        /**
         * 工具产物的结构化数据（如 ImageToolResult 序列化后的 Map）。
         * 由 ReactImplAgent 将 ToolOutput.ssePayload 序列化后填入，
         * SSEPrinter 会将其写入 response.resultMap 以供持久化层存储。
         */
        private Map<String, Object> payload;
    }

    public static Plan formatSteps(Plan plan) {
        Plan newplan = Plan.builder()
                .title(plan.title)
                .steps(new ArrayList<>())
                .stages(new ArrayList<>())
                .stepStatus(new ArrayList<>())
                .notes(new ArrayList<>())
                .build();
        Pattern pattern = Pattern.compile("执行顺序(\\d+)\\.\\s?([\\w\\W]*)\\s?[：:](.*)");
        for (int i = 0; i < plan.getSteps().size(); i++) {
            newplan.getStepStatus().add(plan.getStepStatus().get(i));
            newplan.getNotes().add(plan.getNotes().get(i));

            String step = plan.getSteps().get(i);
            Matcher matcher = pattern.matcher(step);
            if (matcher.find()) {
                newplan.getSteps().add(matcher.group(3).trim());
                newplan.getStages().add(matcher.group(2).trim());
            } else {
                newplan.getSteps().add(step);
                newplan.getStages().add("");
            }
        }
        return newplan;
    }
}
