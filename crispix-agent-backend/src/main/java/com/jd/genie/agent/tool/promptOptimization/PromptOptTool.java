package com.jd.genie.agent.tool.promptOptimization;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.dto.tool.ToolOutput;
import com.jd.genie.agent.dto.tool.ToolChoice;
import com.jd.genie.agent.enums.ToolEventType;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.tool.ToolCollection;
import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.agent.util.ToolFailures;
import com.jd.genie.config.GenieConfig;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * 提示词调优工具：复用项目已配置的默认大模型，对图像生成/编辑提示词进行专业扩写与优化。
 */
@Slf4j
@Data
public class PromptOptTool implements BaseTool {

    private static final String SYSTEM_PROMPT =
            "你是一名顶级的 AI 图像生成提示词工程师（Prompt Engineer），专精电商视觉设计、小红书图文、海报与商业摄影。\n" +
            "你的任务是将用户给出的原始提示词优化为更专业、画面感更强、可直接喂给文生图/图生图模型的高质量提示词。\n\n" +
            "优化原则：\n" +
            "1. 严格保留用户的核心主体、产品卖点、文案与风格意图，不要擅自篡改主题。\n" +
            "2. 从【主体细节、构图景别、光影氛围、材质质感、色彩搭配、画面风格与画质】六个维度补充具体、可视化的视觉描述。\n" +
            "3. 语言保持与用户输入一致（中文输入输出中文，英文输入输出英文）。\n" +
            "4. 直接输出优化后的最终提示词正文，不要输出多余的解释、开场白或 Markdown 标题。";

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
        return "提示词调优工具：接收用户的原始提示词，通过大模型对其进行专业视觉扩写与优化，返回更清晰、画面感更强、出图更稳定的提示词版本。\n\n" +
                "使用时机：用户明确要求优化/改写提示词，或当前提示词过于简短、效果不佳需要改进时。\n\n" +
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

        GenieConfig genieConfig = SpringContextHolder.getApplicationContext().getBean(GenieConfig.class);
        String modelName = StringUtils.defaultIfBlank(genieConfig.getReactModelName(), "doubao-seed-evolving");
        String digitalEmployee = agentContext.getToolCollection().getDigitalEmployee(getName());

        try {
            log.info("{} prompt_opt_tool 开始调优 model={} prompt={}", agentContext.getRequestId(), modelName, prompt);

            LLM llm = new LLM("prompt_opt_agent", modelName, "");
            List<Message> messages = Collections.singletonList(
                    Message.userMessage("请优化以下图像生成提示词：\n" + prompt, null));
            Message systemMessage = Message.systemMessage(SYSTEM_PROMPT, null);

            ToolCollection emptyToolCollection = new ToolCollection();
            emptyToolCollection.setAgentContext(agentContext);

            CompletableFuture<LLM.ToolCallResponse> future = llm.askTool(
                    agentContext, messages, systemMessage, emptyToolCollection,
                    ToolChoice.NONE, 0.7, false, 30000);

            LLM.ToolCallResponse response = future.get();
            String optimized = response != null && StringUtils.isNotBlank(response.getContent())
                    ? response.getContent().trim()
                    : "";

            if (optimized.isBlank()) {
                return ToolFailures.of(ToolEventType.PROMPT_OPT, "prompt_opt_tool 调用失败", "模型返回空结果");
            }

            log.info("{} prompt_opt_tool 完成 len={}", agentContext.getRequestId(), optimized.length());

            Map<String, Object> payload = new HashMap<>();
            payload.put("optimizedPrompt", optimized);
            payload.put("data", optimized);
            payload.put("originalPrompt", prompt);

            return ToolOutput.builder()
                    .llmResult("prompt_opt_tool 调优完成，优化后提示词：" + optimized)
                    .sseEventType(ToolEventType.PROMPT_OPT)
                    .ssePayload(payload)
                    .digitalEmployee(digitalEmployee)
                    .build();

        } catch (Exception e) {
            log.error("{} prompt_opt_tool 调用失败", agentContext.getRequestId(), e);
            return ToolFailures.fromException(ToolEventType.PROMPT_OPT, "prompt_opt_tool 调用失败: ", e);
        }
    }
}
