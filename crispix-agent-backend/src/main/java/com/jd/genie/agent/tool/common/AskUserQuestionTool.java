package com.jd.genie.agent.tool.common;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.tool.ToolOutput;
import com.jd.genie.agent.enums.ToolEventType;
import com.jd.genie.agent.tool.BaseTool;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;

import java.util.*;

/**
 * 结构化向用户提问工具（Human-in-the-Loop）。
 *
 * <p>当任务存在关键设计决策（如风格、排版、配色、尺寸、方案路径等）需要用户确认时，
 * Agent 调用此工具向前端推送交互式选项卡片，并优雅结束当前轮次等待用户点选提交。
 */
@Slf4j
@Data
public class AskUserQuestionTool implements BaseTool {

    private AgentContext agentContext;

    @Override
    public String getName() {
        return "ask_user_question";
    }

    @Override
    public String getToolType() {
        return "ask_user_question";
    }

    @Override
    public String getDisplayName() {
        return "向用户确认";
    }

    @Override
    public String getDescription() {
        return "当需要用户做出关键选择或确认方案（如视觉风格、排版布局、配色、图片张数、执行路径等）时调用此工具。" +
                "前端会渲染交互式单选/多选卡片，用户点选提交后系统会自动将选择作为下一轮消息发回。" +
                "注意：把需要一次性确认的问题打包在一次调用中（1-4 题为宜），调用后本轮将自动暂停等待用户回复。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> optionItem = new HashMap<>();
        optionItem.put("type", "string");

        Map<String, Object> optionsProp = new HashMap<>();
        optionsProp.put("type", "array");
        optionsProp.put("items", optionItem);
        optionsProp.put("description", "提供给用户点击选择的候选项列表（2-6个，推荐项可放首位并标注（推荐））");

        Map<String, Object> questionProps = new LinkedHashMap<>();
        Map<String, Object> qText = new HashMap<>();
        qText.put("type", "string");
        qText.put("description", "清晰简短的问题标题");
        questionProps.put("question", qText);

        questionProps.put("options", optionsProp);

        Map<String, Object> multiSelectProp = new HashMap<>();
        multiSelectProp.put("type", "boolean");
        multiSelectProp.put("description", "是否支持多选，默认 false（单选）");
        questionProps.put("multiSelect", multiSelectProp);

        Map<String, Object> questionItem = new HashMap<>();
        questionItem.put("type", "object");
        questionItem.put("properties", questionProps);
        questionItem.put("required", Arrays.asList("question", "options"));

        Map<String, Object> questionsProp = new HashMap<>();
        questionsProp.put("type", "array");
        questionsProp.put("items", questionItem);
        questionsProp.put("description", "需要用户确认的问题列表（1-4 题）");

        Map<String, Object> titleProp = new HashMap<>();
        titleProp.put("type", "string");
        titleProp.put("description", "可选。确认卡片的顶部标题，例如：请确认小红书图文方案");

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("title", titleProp);
        properties.put("questions", questionsProp);

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        parameters.put("required", Collections.singletonList("questions"));
        return parameters;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Object execute(Object input) {
        if (!(input instanceof Map)) {
            return "Error: invalid arguments for ask_user_question";
        }
        Map<String, Object> params = (Map<String, Object>) input;
        Object rawQuestions = params.get("questions");
        if (!(rawQuestions instanceof List) || ((List<?>) rawQuestions).isEmpty()) {
            return "Error: questions must be a non-empty array";
        }

        String title = params.get("title") != null ? String.valueOf(params.get("title")) : "请确认以下选项";
        List<Map<String, Object>> normalizedQuestions = new ArrayList<>();
        StringBuilder summary = new StringBuilder();
        summary.append("已向用户发出确认问题（").append(title).append("）：\n");

        int idx = 1;
        for (Object item : (List<?>) rawQuestions) {
            if (!(item instanceof Map)) continue;
            Map<String, Object> qMap = (Map<String, Object>) item;
            String qText = qMap.get("question") != null ? String.valueOf(qMap.get("question")) : "";
            boolean multiSelect = Boolean.TRUE.equals(qMap.get("multiSelect"));
            List<String> opts = new ArrayList<>();
            if (qMap.get("options") instanceof List) {
                for (Object o : (List<?>) qMap.get("options")) {
                    if (o != null && !String.valueOf(o).trim().isEmpty()) {
                        opts.add(String.valueOf(o).trim());
                    }
                }
            }
            if (qText.isEmpty() || opts.isEmpty()) continue;

            Map<String, Object> normalized = new LinkedHashMap<>();
            normalized.put("id", "q_" + idx);
            normalized.put("question", qText);
            normalized.put("options", opts);
            normalized.put("multiSelect", multiSelect);
            normalizedQuestions.add(normalized);

            summary.append(idx).append(". ").append(qText)
                    .append(multiSelect ? "（多选）" : "（单选）")
                    .append("：").append(String.join(" / ", opts)).append("\n");
            idx++;
        }

        if (normalizedQuestions.isEmpty()) {
            return "Error: no valid question with options found";
        }

        // 标记本轮进入等待用户输入状态，React/PlanSolve 将在推送完卡片后优雅结束本轮
        if (agentContext != null) {
            agentContext.setWaitingForUserInput(true);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", title);
        payload.put("questions", normalizedQuestions);

        return ToolOutput.builder()
                .llmResult(summary.toString().trim())
                .sseEventType(ToolEventType.ASK_USER_QUESTION)
                .ssePayload(payload)
                .build();
    }
}
