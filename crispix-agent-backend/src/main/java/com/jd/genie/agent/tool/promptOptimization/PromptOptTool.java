package com.jd.genie.agent.tool.promptOptimization;

import com.alibaba.dashscope.app.Application;
import com.alibaba.dashscope.app.ApplicationParam;
import com.alibaba.dashscope.app.ApplicationResult;
import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.tool.ToolOutput;
import com.jd.genie.agent.enums.ToolEventType;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.agent.util.ToolFailures;
import com.jd.genie.config.GenieConfig;
import io.reactivex.Flowable;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;

import java.util.*;

/**
 * 提示词调优工具：调用阿里云百炼应用对用户提示词进行优化。
 */
@Slf4j
@Data
public class PromptOptTool implements BaseTool {

    private AgentContext agentContext;

    @Override
    public String getName() {
        return "prompt_opt_tool";
    }

    @Override
    public String getToolType() {
        return "prompt_opt_tool";
    }

    @Override
    public String getDisplayName() {
        return "提示词优化";
    }

    @Override
    public String getDescription() {
        return "提示词调优工具：接收用户的原始提示词，通过 AI 应用对其进行专业优化，返回更清晰、更有效的提示词版本。\n\n" +
                "使用时机：用户明确要求优化/改写提示词，或当前提示词效果不佳需要改进时。\n\n" +
                "参数说明：\n" +
                "- prompt：必填，需要调优的原始提示词文本\n\n" +
                "返回：经过优化后的提示词文本。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");

        Map<String, Object> properties = new HashMap<>();
        Map<String, Object> promptProperty = new HashMap<>();
        promptProperty.put("type", "string");
        promptProperty.put("description", "必填。需要调优的原始提示词文本。");
        properties.put("prompt", promptProperty);

        parameters.put("properties", properties);
        parameters.put("required", Collections.singletonList("prompt"));
        return parameters;
    }

    @Override
    public Object execute(Object input) {
        Map<String, Object> params = (Map<String, Object>) input;
        String prompt = (String) params.get("prompt");
        if (prompt == null || prompt.isBlank()) {
            return ToolFailures.of(ToolEventType.PROMPT_OPT, "prompt_opt_tool 调用失败", "prompt 不能为空");
        }

        GenieConfig config = SpringContextHolder.getApplicationContext().getBean(GenieConfig.class);
        String apiKey = config.getPromptOptDashscopeApiKey();
        String appId = config.getPromptOptAppId();

        if (apiKey == null || apiKey.isBlank() || appId == null || appId.isBlank()) {
            return ToolFailures.of(ToolEventType.PROMPT_OPT, "prompt_opt_tool 调用失败", "dashscope-api-key 或 app-id 未配置");
        }

        String digitalEmployee = agentContext.getToolCollection().getDigitalEmployee(getName());

        try {
            log.info("{} prompt_opt_tool 开始调优 prompt={}", agentContext.getRequestId(), prompt);

            StringBuilder fullContent = new StringBuilder();
            ApplicationParam appParam = ApplicationParam.builder()
                    .apiKey(apiKey)
                    .appId(appId)
                    .prompt(prompt)
                    .incrementalOutput(true)
                    .build();

            Flowable<ApplicationResult> result = new Application().streamCall(appParam);
            result.blockingForEach(data -> fullContent.append(data.getOutput().getText()));

            String optimized = fullContent.toString();
            log.info("{} prompt_opt_tool 完成", agentContext.getRequestId());

            return ToolOutput.builder()
                    .llmResult("prompt_opt_tool 调优完成，优化后提示词：" + optimized)
                    .sseEventType(ToolEventType.PROMPT_OPT)
                    .ssePayload(Map.of("optimizedPrompt", optimized, "originalPrompt", prompt))
                    .digitalEmployee(digitalEmployee)
                    .build();

        } catch (Exception e) {
            log.error("{} prompt_opt_tool 调用失败", agentContext.getRequestId(), e);
            return ToolFailures.fromException(ToolEventType.PROMPT_OPT, "prompt_opt_tool 调用失败: ", e);
        }
    }
}
