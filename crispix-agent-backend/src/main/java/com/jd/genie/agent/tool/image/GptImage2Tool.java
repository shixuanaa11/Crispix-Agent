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
import com.jd.genie.manager.WaveSpeedManager;
import com.jd.genie.manager.upload.UrlPictureUploadTemplateImpl;
import com.jd.genie.model.req.wavespeed.GptImage2Req;
import com.jd.genie.model.response.UploadPictureResult;
import com.jd.genie.model.response.wavespeed.GptImage2Response;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * gpt-image-2 文生图工具（WaveSpeed）
 */
@Slf4j
@Data
@Component
public class GptImage2Tool implements BaseTool {

    private AgentContext agentContext;

    @Override
    public String getName() {
        return "gptimage2_image_generation_tool";
    }

    @Override
    public String getToolType() {
        return "image";
    }

    @Override
    public String getDisplayName() {
        return "Gpt-Image-2";
    }

    @Override
    public String getDescription() {
        return "基于 WaveSpeed 的 OpenAI gpt-image-2 模型的生图工具：可纯文本生成，也可提供参考图进行生成/编辑；支持设置长宽比。\n\n" +
                "【参数格式约定】\n" +
                "本工具接受 fileId 而不是 URL：\n" +
                "- fileId 格式：file_xxxxxx（file_ 前缀 + 字母数字）\n" +
                "- 来源：System Prompt 中的 <files> manifest 或 list_session_files 工具\n" +
                "- 错误示范：传入 \"https://...\" URL 会失败\n" +
                "- 正确示范：传入 \"file_a1b2c3d4e5f6...\"";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> prompt = new HashMap<>();
        prompt.put("type", "string");
        prompt.put("description", "必填。图像生成提示词（中英文均可），建议包含主体、风格、场景、光照、构图等描述。");

        Map<String, Object> imageInputParam = new HashMap<>();
        imageInputParam.put("type", "array");
        imageInputParam.put("description",
                "可选。参考图 fileId 数组，每个元素是 file_xxxxxx 格式的稳定 ID（不是 URL）；" +
                "传入后将调用 gpt-image-2 edit 接口。从 <files> manifest 或 list_session_files 工具获取。");
        imageInputParam.put("minItems", 1);
        Map<String, Object> imageInputItem = new HashMap<>();
        imageInputItem.put("type", "string");
        imageInputParam.put("items", imageInputItem);

        Map<String, Object> aspectRatio = new HashMap<>();
        aspectRatio.put("type", "string");
        aspectRatio.put("description", "可选。长宽比仅允许填写以下值之一：\n" +
                "\"1:1\",\n\"3:2\",\n\"2:3\",\n\"3:4\",\n\"4:3\",\n\"4:5\",\n\"5:4\",\n\"9:16\",\n\"16:9\",\n\"21:9\"");

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        Map<String, Object> properties = new HashMap<>();
        properties.put("prompt", prompt);
        properties.put("image_file_ids", imageInputParam);
        properties.put("aspect_ratio", aspectRatio);
        parameters.put("properties", properties);
        parameters.put("required", Arrays.asList("prompt"));
        return parameters;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Object execute(Object input) {
        long startTime = System.currentTimeMillis();
        try {
            Map<String, Object> params = (Map<String, Object>) input;
            String prompt = (String) params.get("prompt");
            List<String> rawList = resolveImageInputs(params);
            List<String> imageInputList = resolveFileIdsToUrls(rawList);
            String aspectRatio = (String) params.get("aspect_ratio");

            if (prompt == null || prompt.trim().isEmpty()) {
                String errMessage = "图像提示词不能为空";
                log.error("{} {}", agentContext.getRequestId(), errMessage);
                return errMessage;
            }

            GptImage2Req req = new GptImage2Req();
            req.setPrompt(prompt);
            if (!imageInputList.isEmpty()) {
                req.setImages(imageInputList);
            }
            if (aspectRatio != null && !aspectRatio.trim().isEmpty()) {
                req.setAspect_ratio(aspectRatio);
            }

            WaveSpeedManager waveSpeedManager = SpringContextHolder.getApplicationContext().getBean(WaveSpeedManager.class);
            boolean hasRefImages = !imageInputList.isEmpty();
            GptImage2Response response = hasRefImages ? waveSpeedManager.gptImage2Edited(req) : waveSpeedManager.gptImage2(req);
            if (response == null || !response.isCompletedWithOutput()) {
                String errMsg = RelayErrorUtil.fromWaveSpeed(response);
                String summary = hasRefImages ? "gpt-image-2 edit 失败" : "gpt-image-2 文生图失败";
                return ToolFailures.of(ToolEventType.IMAGE, summary, errMsg);
            }

            String imageUrl = response.getData().getOutputs().get(0);
            String uploadPathPrefix = String.format("%s/save/gptimage2", "test1122");
            UrlPictureUploadTemplateImpl uploader = SpringContextHolder.getApplicationContext().getBean(UrlPictureUploadTemplateImpl.class);
            UploadPictureResult uploadPictureResult = uploader.uploadPicture(imageUrl, uploadPathPrefix);
            String cosUrl = uploadPictureResult.getUrl();

            String producedFileId = registerProducedImage(cosUrl);

            ImageToolResult imageToolResult = ImageToolResult.builder()
                    .commend(hasRefImages ? "gpt-image-2 edit" : "gpt-image-2 生图")
                    .url(cosUrl)
                    .name(uploadPictureResult.getPicName())
                    .picSize(uploadPictureResult.getPicSize())
                    .picHeight(uploadPictureResult.getPicHeight())
                    .picWidth(uploadPictureResult.getPicWidth())
                    .picScale(uploadPictureResult.getPicScale())
                    .picColor(uploadPictureResult.getPicColor())
                    .picFormat(uploadPictureResult.getPicFormat())
                    .build();

            StringBuilder descBuilder = new StringBuilder(hasRefImages ? "由 gpt-image-2 edit 工具生成。" : "由 gpt-image-2 文生图工具生成。");
            String shortPrompt = prompt.length() > 50 ? prompt.substring(0, 50) + "..." : prompt;
            descBuilder.append("指令: [").append(shortPrompt).append("]。");
            if (hasRefImages) {
                descBuilder.append("参考图(").append(rawList.size()).append("张 fileId)。");
            }
            if (aspectRatio != null && !aspectRatio.trim().isEmpty()) {
                descBuilder.append("长宽比: ").append(aspectRatio).append("。");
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
                    ? String.format("gptimage2_image_generation_tool 图像生成成功。产出图 file_id=%s，文件名=%s。（后续调用其他图像工具时请使用此 file_id）",
                        producedFileId, uploadPictureResult.getPicName())
                    : "gptimage2_image_generation_tool 图像生成成功，生成图像链接: " + cosUrl;

            log.info("{} gptimage2_image_generation_tool completed in {}ms, producedFileId={}",
                    agentContext.getRequestId(), System.currentTimeMillis() - startTime, producedFileId);
            return ToolOutput.builder()
                    .llmResult(llmResult)
                    .sseEventType(ToolEventType.IMAGE)
                    .ssePayload(imageToolResult)
                    .digitalEmployee(digitalEmployee)
                    .build();
        } catch (Exception e) {
            log.error("{} gptimage2_image_generation_tool error", agentContext.getRequestId(), e);
            return ToolFailures.fromException(ToolEventType.IMAGE, "gptimage2_image_generation_tool 图像生成失败: ", e);
        }
    }

    @SuppressWarnings("unchecked")
    private List<String> resolveImageInputs(Map<String, Object> params) {
        Object v = params.get("image_file_ids");
        if (v == null) {
            v = params.get("image_input");
            if (v != null) {
                log.warn("{} gptimage2_image_generation_tool 收到旧字段 image_input，建议使用 image_file_ids",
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

    private List<String> resolveFileIdsToUrls(List<String> raw) {
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        List<String> fileIds = new ArrayList<>();
        List<String> directUrls = new ArrayList<>();
        for (String s : raw) {
            if (StringUtils.isBlank(s)) continue;
            if (s.startsWith("file_")) fileIds.add(s);
            else if (s.startsWith("http")) {
                log.warn("{} gptimage2_image_generation_tool 收到 URL 入参（兼容模式）: {}", agentContext.getRequestId(), s);
                directUrls.add(s);
            }
        }
        List<String> result = new ArrayList<>();
        if (!fileIds.isEmpty()) {
            try {
                PictureService picSvc = SpringContextHolder.getApplicationContext().getBean(PictureService.class);
                List<String> urls = picSvc.getImageUrlsByFileIds(fileIds);
                if (urls != null) result.addAll(urls);
            } catch (Exception e) {
                log.error("{} gptimage2_image_generation_tool fileId→URL 解析失败: {}", agentContext.getRequestId(), e.getMessage());
            }
        }
        result.addAll(directUrls);
        return result;
    }

    private String registerProducedImage(String cosUrl) {
        try {
            PictureService picSvc = SpringContextHolder.getApplicationContext().getBean(PictureService.class);
            return picSvc.convertImageUrlToFileId(cosUrl, "system", "tool/gptimage2");
        } catch (Exception e) {
            log.error("{} gptimage2_image_generation_tool 产出图 fileId 注册失败 cosUrl={}: {}",
                    agentContext.getRequestId(), cosUrl, e.getMessage());
            return null;
        }
    }
}
