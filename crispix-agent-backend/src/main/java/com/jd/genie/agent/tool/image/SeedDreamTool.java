package com.jd.genie.agent.tool.image;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.File;
import com.jd.genie.agent.dto.tool.ToolOutput;
import com.jd.genie.agent.enums.ToolEventType;
import com.jd.genie.agent.dto.tool.image.ImageToolResult;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.util.RelayErrorUtil;
import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.agent.util.ToolFailures;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.manager.ReplicateManager;
import com.jd.genie.manager.upload.UrlPictureUploadTemplateImpl;
import com.jd.genie.model.req.replicate.SeedDreamReq;
import com.jd.genie.model.response.replicate.SeedDreamResponse;
import com.jd.genie.model.response.UploadPictureResult;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;

@Slf4j
@Data
@Component
public class SeedDreamTool implements BaseTool {

    private AgentContext agentContext;

    @Autowired
    private ReplicateManager replicateManager;

    @Override
    public String getName() {
        return "seedDream_image_editing_tool";
    }

    @Override
    public String getToolType() {
        return "image";
    }

    @Override
    public String getDisplayName() {
        return "SeedDream 4.5";
    }

    @Override
    public String getDescription() {
        return "该工具是支持高分辨率的多功能图像生成与编辑引擎。它：\n" +
                "\n" +
                "【参数格式约定】\n" +
                "本工具接受 fileId 而不是 URL：\n" +
                "- fileId 格式：file_xxxxxx（file_ 前缀 + 字母数字）\n" +
                "- 来源 1：System Prompt 中的 <files> manifest\n" +
                "- 来源 2：list_session_files 工具的返回结果\n" +
                "- 来源 3：本工具或其他图像工具返回结果里的 file_id=...\n" +
                "- 错误示范：传入 \"https://cos.crispix.fun/...\" 等 URL 会失败\n" +
                "- 正确示范：传入 \"file_a1b2c3d4e5f6...\"\n" +
                "\n" +
                "1. 接收用户以自然语言描述的图像创建或编辑指令，支持中文语境下的精准理解与表达；\n" +
                "2. 基于统一的多任务模型框架，在同一模型中处理从文生图到常见对象级编辑（如删除、替换、局部修补）的完整流程；\n" +
                "3. 最高可生成 4K 超高清分辨率的输出，满足专业级画质需求，并在推理速度上进行了显著优化；\n" +
                "4. 支持多参考图像融合、批处理操作，以及在指令引导下生成教育图表、技术插图等复杂的结构化内容；\n" +
                "5. 专注于根据当前输入指令和参考图像即时生成结果，不具备对历史版本或外部知识库的访问能力，更适合高精度、高分辨率和中文表达场景。\n" +
                "**适用示例**：\n" +
                "\n" +
                "* 用户要求\"生成一张 4K 分辨率的科幻城市壁纸\"。\n" +
                "* 用户要求\"在中文海报中替换掉某个文字或物体\"。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> imageInputParam = new HashMap<>();
        imageInputParam.put("type", "array");
        imageInputParam.put("description",
                "输入参考图的 fileId 数组（不是 URL）。每个元素必须是 file_xxxxxx 格式，" +
                "可从 System Prompt 的 <files> manifest 中读取，或调用 list_session_files 工具查询。" +
                "示例：[\"file_a1b2c3...\"]。即使只传 1 张也必须用数组格式。可为空数组（纯文生图时不传参考图）。");
        imageInputParam.put("minItems", 0);
        Map<String, Object> imageInputItem = new HashMap<>();
        imageInputItem.put("type", "string");
        imageInputParam.put("items", imageInputItem);

        Map<String, Object> imagePromptParam = new HashMap<>();
        imagePromptParam.put("type", "string");
        imagePromptParam.put("description", "字符串（中英都可，根据实际情况选择）\n" +
                "描述：您想要生成的内容文本描述，或如何编辑给定图像的指令，可包含分辨率、风格、细节要求。");

        Map<String, Object> size = new HashMap<>();
        size.put("type", "string");
        size.put("description", "图像分辨率：仅支持 \"2K\"（2048 像素）、\"4K\"（4096 像素）或 \"custom\"。建议默认 \"2K\"，如果用户特别指定要 4K，则传 \"4K\"。请勿传 1K。");

        Map<String, Object> aspect_ratio = new HashMap<>();
        aspect_ratio.put("type", "string");
        aspect_ratio.put("description", "可选。长宽比仅允许填写以下值之一：\n" +
                "\"match_input_image\",\n\"1:1\",\n\"1:4\",\n\"1:8\",\n\"2:3\",\n\"3:2\",\n\"3:4\",\n" +
                "\"4:1\",\n\"4:3\",\n\"4:5\",\n\"5:4\",\n\"8:1\",\n\"9:16\",\n\"16:9\",\n\"21:9\"");

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        Map<String, Object> properties = new HashMap<>();
        properties.put("prompt", imagePromptParam);
        properties.put("image_file_ids", imageInputParam);
        properties.put("size", size);
        properties.put("aspect_ratio", aspect_ratio);
        parameters.put("properties", properties);
        parameters.put("required", Arrays.asList("prompt", "aspect_ratio", "size"));
        return parameters;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Object execute(Object input) {
        long startTime = System.currentTimeMillis();
        try {
            Map<String, Object> params = (Map<String, Object>) input;
            List<String> rawList = resolveImageInputs(params);
            List<String> imageInputList = resolveFileIdsToUrls(rawList);

            String imagePrompt = (String) params.get("prompt");
            String size = (String) params.get("size");
            String aspect_ratio = (String) params.get("aspect_ratio");

            if (imagePrompt == null || imagePrompt.trim().isEmpty()) {
                String errMessage = "图像编辑指令不能为空";
                log.error("{} {}", agentContext.getRequestId(), errMessage);
                return errMessage;
            }
            if (aspect_ratio == null) {
                String errMessage = "图片尺寸不能为空";
                log.error("{} {}", agentContext.getRequestId(), errMessage);
                return errMessage;
            }
            if (size == null || size.trim().isEmpty()) {
                size = "2K";
            } else {
                String normalized = size.trim().toUpperCase(Locale.ROOT);
                if ("1K".equals(normalized) || "2K".equals(normalized)) {
                    size = "2K";
                } else if ("4K".equals(normalized)) {
                    size = "4K";
                } else if ("CUSTOM".equals(normalized)) {
                    size = "custom";
                }
            }

            SeedDreamReq req = new SeedDreamReq();
            SeedDreamReq.Input reqInput = new SeedDreamReq.Input();
            reqInput.setPrompt(imagePrompt);
            reqInput.setImage_input(imageInputList.isEmpty() ? null : imageInputList);
            reqInput.setAspect_ratio(aspect_ratio);
            reqInput.setSize(size);
            req.setInput(reqInput);

            ReplicateManager manager = this.replicateManager != null
                    ? this.replicateManager
                    : SpringContextHolder.getApplicationContext().getBean(ReplicateManager.class);
            SeedDreamResponse response = manager.seedDreamImageEdited(req);
            String editedImageUrl = null;
            if (response != null && response.getOutput() != null && !response.getOutput().isEmpty()) {
                editedImageUrl = response.getOutput().get(0);
            }

            if (editedImageUrl == null) {
                String errMsg = RelayErrorUtil.fromReplicate(response);
                return ToolFailures.of(ToolEventType.IMAGE, "seedDream_image_editing_tool 图像编辑失败", errMsg);
            }

            String uploadPathPrefix = String.format("%s/save/seedDream", "test1122");
            UrlPictureUploadTemplateImpl urlPictureUploadTemplate =
                    SpringContextHolder.getApplicationContext().getBean(UrlPictureUploadTemplateImpl.class);
            UploadPictureResult uploadPictureResult = urlPictureUploadTemplate.uploadPicture(editedImageUrl, uploadPathPrefix);
            String cosUrl = uploadPictureResult.getUrl();

            String producedFileId = registerProducedImage(cosUrl);

            ImageToolResult imageToolResult = ImageToolResult.builder()
                    .commend("seedDream 4.5 生图")
                    .url(cosUrl)
                    .name(uploadPictureResult.getPicName())
                    .picSize(uploadPictureResult.getPicSize())
                    .picHeight(uploadPictureResult.getPicHeight())
                    .picWidth(uploadPictureResult.getPicWidth())
                    .picScale(uploadPictureResult.getPicScale())
                    .picColor(uploadPictureResult.getPicColor())
                    .picFormat(uploadPictureResult.getPicFormat())
                    .build();

            StringBuilder descBuilder = new StringBuilder("由 SeedDream 工具生成。");
            if (!imagePrompt.isEmpty()) {
                String shortPrompt = imagePrompt.length() > 50 ? imagePrompt.substring(0, 50) + "..." : imagePrompt;
                descBuilder.append("指令: [").append(shortPrompt).append("]。");
            }
            descBuilder.append("尺寸: ").append(size).append("。");
            if (!rawList.isEmpty()) {
                descBuilder.append("参考图(").append(rawList.size()).append("张 fileId): ")
                        .append(String.join(", ", rawList)).append("。");
            }

            String digitalEmployee = agentContext.getToolCollection().getDigitalEmployee(getName());
            File file = File.builder()
                    .fileId(producedFileId)
                    .ossUrl(cosUrl)
                    .fileName(uploadPictureResult.getPicName())
                    .fileType(uploadPictureResult.getPicFormat())
                    .fileSize(uploadPictureResult.getPicSize() != null ? uploadPictureResult.getPicSize().intValue() : 0)
                    .description(descBuilder.toString())
                    .isInternalFile(false)
                    .build();
            agentContext.getProductFiles().add(file);
            agentContext.getTaskProductFiles().add(file);

            String llmResult = StringUtils.isNotBlank(producedFileId)
                    ? String.format("seedDream_image_editing_tool 高级图像编辑成功。产出图 file_id=%s，文件名=%s。（后续调用其他图像工具时请使用此 file_id）",
                        producedFileId, uploadPictureResult.getPicName())
                    : "seedDream_image_editing_tool 高级图像编辑成功，编辑后图像链接: " + cosUrl;

            log.info("{} seedDream_image_editing_tool completed in {}ms, producedFileId={}",
                    agentContext.getRequestId(), System.currentTimeMillis() - startTime, producedFileId);
            return ToolOutput.builder()
                    .llmResult(llmResult)
                    .sseEventType(ToolEventType.IMAGE)
                    .ssePayload(imageToolResult)
                    .digitalEmployee(digitalEmployee)
                    .build();

        } catch (Exception e) {
            log.error("{} seedDream_image_editing_tool error", agentContext.getRequestId(), e);
            return ToolFailures.fromException(ToolEventType.IMAGE, "seedDream_image_editing_tool 图像编辑失败: ", e);
        }
    }

    /** 兼容期：优先取 image_file_ids，降级读旧字段 image_input。 */
    @SuppressWarnings("unchecked")
    private List<String> resolveImageInputs(Map<String, Object> params) {
        Object v = params.get("image_file_ids");
        if (v == null) {
            v = params.get("image_input");
            if (v != null) {
                log.warn("{} seedDream_image_editing_tool 收到旧字段 image_input，建议 LLM 使用 image_file_ids",
                        agentContext.getRequestId());
            }
        }
        if (v == null) return Collections.emptyList();
        List<?> raw = (List<?>) v;
        List<String> result = new ArrayList<>();
        for (Object item : raw) {
            if (item != null) result.add(item.toString());
        }
        return result;
    }

    /**
     * fileId → URL，混合输入兼容：
     * - "file_xxx..." 走 PictureService.getImageUrlsByFileIds
     * - "https://..." 走 fallback 直接透传（旧参数兼容）
     */
    private List<String> resolveFileIdsToUrls(List<String> raw) {
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        List<String> fileIds = new ArrayList<>();
        List<String> directUrls = new ArrayList<>();
        for (String s : raw) {
            if (StringUtils.isBlank(s)) continue;
            if (s.startsWith("file_")) fileIds.add(s);
            else if (s.startsWith("http")) {
                log.warn("{} seedDream_image_editing_tool 收到 URL 入参（兼容模式）: {}", agentContext.getRequestId(), s);
                directUrls.add(s);
            } else {
                log.warn("{} seedDream_image_editing_tool 收到非法图片标识: {}", agentContext.getRequestId(), s);
            }
        }
        List<String> result = new ArrayList<>();
        if (!fileIds.isEmpty()) {
            try {
                PictureService picSvc = SpringContextHolder.getApplicationContext().getBean(PictureService.class);
                List<String> urls = picSvc.getImageUrlsByFileIds(fileIds);
                if (urls != null) result.addAll(urls);
            } catch (Exception e) {
                log.error("{} seedDream_image_editing_tool fileId→URL 解析失败: {}", agentContext.getRequestId(), e.getMessage());
            }
        }
        result.addAll(directUrls);
        return result;
    }

    /** 将产出图 cosUrl 注册到 picture 表，返回 fileId。失败时返回 null（不阻断主流程）。 */
    private String registerProducedImage(String cosUrl) {
        try {
            PictureService picSvc = SpringContextHolder.getApplicationContext().getBean(PictureService.class);
            return picSvc.convertImageUrlToFileId(cosUrl, "system", "tool/seedDream");
        } catch (Exception e) {
            log.error("{} seedDream_image_editing_tool 产出图 fileId 注册失败 cosUrl={}: {}",
                    agentContext.getRequestId(), cosUrl, e.getMessage());
            return null;
        }
    }
}
