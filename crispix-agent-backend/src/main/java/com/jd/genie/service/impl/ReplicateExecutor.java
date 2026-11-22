package com.jd.genie.service.impl;

import com.jd.genie.common.ErrorCode;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.data.entity.Picture;
import com.jd.genie.exception.BesinessException;
import com.jd.genie.manager.ReplicateManager;
import com.jd.genie.model.req.replicate.NanoBanana2Req;
import com.jd.genie.model.req.replicate.NanoBananaProReq;
import com.jd.genie.model.response.replicate.NanoBananaProResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Replicate 平台 NanoBanana Pro 调用封装。
 * 仅使用 replicate 包下的 NanoBananaProReq / NanoBananaProResponse，与 WaveSpeed 的 Req/Response 隔离。
 */
@Slf4j
@Component
public class ReplicateExecutor {

    @Autowired
    private ReplicateManager replicateManager;
    @Autowired
    private PictureService pictureService;

    /**
     * 通用执行封装：调用 Replicate nano-banana-pro，返回输出图 URL 列表。
     *
     * @param imageFileId  参考图 fileId（必填）
     * @param prompt       提示词（已经包含业务侧拼接好的内容）
     * @param outputFormat 输出格式，如 "jpg"、"png"，可为 null 使用默认
     * @param aspectRatio  长宽比，可为 null
     */
    public List<String> nanobananaProExecute(String imageFileId, String prompt, String outputFormat, String aspectRatio) {
        NanoBananaProReq req = buildBananaProReq(imageFileId, prompt, outputFormat, aspectRatio);
        NanoBananaProResponse response = replicateManager.nanoBananaProImageEdited(req);
        if (response == null || response.getOutput() == null || response.getOutput().isEmpty()) {
            return Collections.emptyList();
        }
        List<String> urls = new ArrayList<>();
        urls.add(response.getOutput());
        return urls;
    }

    /**
     * 执行 NanoBanana 2 提示词类工具，返回输出图 URL 列表。
     *
     * @param imageFileId     参考图 fileId（必填）
     * @param prompt         提示词（可含后续追加的 extraDescription）
     * @param outputFormat   输出格式，如 "jpg"、"png"，可为 null 默认 jpg
     * @param aspectRatio    长宽比，可为 null

     */
    public List<String> nanobanana2Execute(String imageFileId, String prompt, String outputFormat,
                                           String aspectRatio) {
       NanoBanana2Req req = buildBanana2Req(imageFileId, prompt, outputFormat, aspectRatio);
       NanoBananaProResponse response = replicateManager.nanoBanana2ImageEdited(req);
        if (response == null || response.getOutput() == null || response.getOutput().isEmpty()) {
            return Collections.emptyList();
        }
        List<String> urls = new ArrayList<>();
        urls.add(response.getOutput());
        return urls;
    }

    private NanoBananaProReq buildBananaProReq(String imageFileId, String prompt, String outputFormat, String aspectRatio) {
        if (imageFileId == null || imageFileId.trim().isEmpty()) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "缺少图片");
        }
        Picture picture = pictureService.getById(imageFileId);
        if (picture == null || picture.getUrl() == null) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "图片不存在: " + imageFileId);
        }
        NanoBananaProReq req = new NanoBananaProReq();
        NanoBananaProReq.Input input = new NanoBananaProReq.Input();
        input.setImage_input(Collections.singletonList(picture.getUrl()));
        input.setPrompt(prompt);
        input.setOutput_format(outputFormat);
        input.setAspect_ratio(aspectRatio);
        req.setInput(input);
        return req;
    }

    private NanoBanana2Req buildBanana2Req(String imageFileId, String prompt, String outputFormat, String aspectRatio) {
        if (imageFileId == null || imageFileId.trim().isEmpty()) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "缺少图片");
        }
        Picture picture = pictureService.getById(imageFileId);
        if (picture == null || picture.getUrl() == null) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "图片不存在: " + imageFileId);
        }
        NanoBanana2Req req = new NanoBanana2Req();
        NanoBanana2Req.Input input = new NanoBanana2Req.Input();
        input.setImage_input(Collections.singletonList(picture.getUrl()));
        input.setPrompt(prompt);
        input.setOutput_format(outputFormat);
        input.setAspect_ratio(aspectRatio);
        req.setInput(input);
        return req;
    }
}
