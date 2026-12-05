package com.jd.genie.agent.tool.imageOCR;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.dto.tool.ToolChoice;
import com.jd.genie.agent.dto.tool.ToolOutput;
import com.jd.genie.agent.enums.ToolEventType;
import com.jd.genie.agent.dto.tool.image.ocr.ImageOCRToolResult;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.tool.ToolCollection;
import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.agent.util.ToolFailures;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.data.Service.PictureService;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * 图像视觉理解工具：调用多模态 LLM 对图片进行详细文字描述。
 * 不具备生成/编辑图像能力，仅限视觉理解输出。
 */
@Slf4j
@Data
public class ImageOcrTool implements BaseTool {

    private AgentContext agentContext;
    private String systemPrompt;

    @Override
    public String getName() {
        return "image_ocr_tool";
    }

    @Override
    public String getToolType() {
        return "image_ocr";
    }

    @Override
    public String getDisplayName() {
        return "视觉理解";
    }

    @Override
    public String getDescription() {
        return "该工具是专注于图像内容解析与理解的智能分析引擎。\n\n" +
                "【参数格式约定】\n" +
                "本工具接受 fileId 而不是 URL：\n" +
                "- fileId 格式：file_xxxxxx（file_ 前缀 + 字母数字）\n" +
                "- 来源：System Prompt 中的 <session_files> manifest 或 list_session_files 工具\n" +
                "- 错误示范：传入 \"https://...\" URL\n" +
                "- 正确示范：传入 \"file_a1b2c3d4e5f6...\"\n\n" +
                "它：\n\n" +
                "1. 接收用户提供的图片输入，并输出详细的文字描述；\n" +
                "2. 从主体内容、场景设定、风格参考、色调色彩、构图视角、细节补充等多个维度进行系统化分析；\n" +
                "3. 在描述稳定性方面表现突出：能够保证输出结果在信息完整性、语言连贯性和中立性上的高度一致；\n" +
                "   特别适合需要多角度、结构化图像描述的任务；\n" +
                "4. 特别擅长复杂画面元素的分解、细节特征的补充，以及风格与色调的观察性分析；\n" +
                "5. 不具备生成或编辑图像的能力，仅限于视觉理解和语言化表达。\n\n" +
                "适用示例：\n" +
                "* 用户要求「描述这张照片的主要人物、场景和氛围」。\n" +
                "* 用户要求「分析插画的风格、构图方式和配色特点」。\n" +
                "* 用户提供一张风景图，希望得到细致的环境与细节描述。\n\n" +
                "返回：连贯的中文文字描述，涵盖主体、场景、风格、色调、构图、细节六个维度。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");

        Map<String, Object> properties = new HashMap<>();

        Map<String, Object> promptProperty = new HashMap<>();
        promptProperty.put("type", "string");
        promptProperty.put("description", "必填。对图片的提问或分析角度说明，例如：「描述主体人物的外貌和表情」。");
        properties.put("prompt", promptProperty);

        Map<String, Object> imageFileIdProperty = new HashMap<>();
        imageFileIdProperty.put("type", "string");
        imageFileIdProperty.put("description",
                "必填。待分析图片的 fileId（file_xxxxxx 格式，不是 URL）。" +
                "从 System Prompt 的 <session_files> manifest 或 list_session_files 工具获取。");
        properties.put("image_file_id", imageFileIdProperty);

        parameters.put("properties", properties);
        parameters.put("required", Arrays.asList("prompt", "image_file_id"));

        return parameters;
    }

    @Override
    public Object execute(Object input) {
        try {
            GenieConfig genieConfig = SpringContextHolder.getApplicationContext().getBean(GenieConfig.class);
            String visionModel = StringUtils.defaultIfBlank(genieConfig.getReactModelName(), "doubao-seed-evolving");
            LLM llm = new LLM("image_ocr_agent", visionModel, "");
            Map<String, Object> params = (Map<String, Object>) input;
            String prompt = (String) params.get("prompt");

            // 优先取 image_file_id（新字段），降级兼容旧字段 imageUrl
            String rawRef = (String) params.get("image_file_id");
            if (rawRef == null) {
                rawRef = (String) params.get("imageUrl");
                if (rawRef != null) {
                    log.warn("{} image_ocr_tool 收到旧字段 imageUrl，建议使用 image_file_id", agentContext.getRequestId());
                }
            }
            String imageUrl = resolveToUrl(rawRef);

            if (prompt == null || prompt.isBlank()) {
                return ToolFailures.of(ToolEventType.IMAGE_OCR, "image_ocr_tool 调用失败", "prompt 不能为空");
            }
            if (imageUrl == null || imageUrl.isBlank()) {
                return ToolFailures.of(ToolEventType.IMAGE_OCR, "image_ocr_tool 调用失败", "image_file_id 不能为空或无法解析");
            }

            log.info("{} image_ocr_tool 调用 prompt={} ref={}", agentContext.getRequestId(), prompt, rawRef);

            List<Message> messages = Collections.singletonList(Message.userMessage(prompt, imageUrl));
            Message systemMessage = Message.systemMessage(
                    "你是一名专业的视觉理解助手。你的唯一任务是根据输入的图片进行详细的文字描述。\n" +
                    "输出必须是自然语言描述，不要输出代码、推理过程或对话格式。\n\n" +
                    "请从以下角度展开：\n" +
                    "1. 主体内容：图片中的主要对象或人物及其外观特征。\n" +
                    "2. 场景设定：背景环境、地点、氛围和空间布局。\n" +
                    "3. 风格参考：画面风格（写实、插画、卡通、摄影、3D渲染等）。\n" +
                    "4. 色调与色彩：整体色调（明亮/暗色/冷色/暖色）、主要配色。\n" +
                    "5. 构图与视角：镜头角度（俯视/仰视/平视等）、画面构图方式。\n" +
                    "6. 细节补充：值得注意的小元素、装饰、动作或质感。\n\n" +
                    "回答必须是连贯的中文文字描述，不要添加额外说明。", null);

            ToolCollection emptyToolCollection = new ToolCollection();
            emptyToolCollection.setAgentContext(agentContext);

            CompletableFuture<LLM.ToolCallResponse> future = llm.askTool(
                    agentContext, messages, systemMessage, emptyToolCollection,
                    ToolChoice.NONE, 0.7, false, 30000);

            LLM.ToolCallResponse response = future.get();
            log.info("{} image_ocr_tool 响应完成", agentContext.getRequestId());

            ImageOCRToolResult ocrResult = ImageOCRToolResult.builder()
                    .content(response.getContent())
                    .commend("图像视觉理解")
                    .build();

            return ToolOutput.builder()
                    .llmResult("image_ocr_tool 视觉理解成功：" + response.getContent())
                    .sseEventType(ToolEventType.IMAGE_OCR)
                    .ssePayload(ocrResult)
                    .digitalEmployee(null)
                    .build();

        } catch (Exception e) {
            log.error("{} image_ocr_tool 调用失败", agentContext.getRequestId(), e);
            return ToolFailures.fromException(ToolEventType.IMAGE_OCR, "image_ocr_tool 调用失败: ", e);
        }
    }

    /**
     * 将 fileId 或 URL 统一解析为可访问的图片 URL。
     * - "file_xxx" → PictureService 查询
     * - "http(s)://..." → 直接使用（兼容旧参数）
     */
    private String resolveToUrl(String ref) {
        if (StringUtils.isBlank(ref)) return null;
        if (ref.startsWith("file_")) {
            try {
                PictureService picSvc = SpringContextHolder.getApplicationContext().getBean(PictureService.class);
                List<String> urls = picSvc.getImageUrlsByFileIds(Collections.singletonList(ref));
                return (urls != null && !urls.isEmpty()) ? urls.get(0) : null;
            } catch (Exception e) {
                log.error("{} image_ocr_tool fileId→URL 解析失败 ref={}: {}", agentContext.getRequestId(), ref, e.getMessage());
                return null;
            }
        }
        if (ref.startsWith("http")) return ref;
        return null;
    }
}
