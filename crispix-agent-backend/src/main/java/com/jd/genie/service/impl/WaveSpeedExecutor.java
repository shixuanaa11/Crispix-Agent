package com.jd.genie.service.impl;

import com.jd.genie.common.ErrorCode;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.data.entity.Picture;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.manager.WaveSpeedManager;
import com.jd.genie.model.req.wavespeed.NanoBananaProReq;
import com.jd.genie.model.response.wavespeed.NanoBananaProResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * WaveSpeed 平台 NanoBanana系列模型的调用封装。
 * 仅使用 wavespeed 包下的 NanoBananaProReq / NanoBananaProResponse，与 Replicate 的 Req/Response 隔离。
 */
@Component
public class WaveSpeedExecutor {

    @Autowired
    private WaveSpeedManager waveSpeedManager;
    @Autowired
    private PictureService pictureService;

    /**
     * 执行 NanoBanana Pro 提示词类工具，返回输出图 URL 列表。
     *
     * @param imageFileId   参考图 fileId（必填）
     * @param prompt        完整提示词（外层已拼接好 extraDescription）
     * @param outputFormat  输出格式，如 "jpg"、"png"，可为 null 默认 jpeg
     * @param aspectRatio   长宽比，可为 null
     */
    public List<String> nanobananaProExecute(String imageFileId, String prompt, String outputFormat,
                                String aspectRatio) {
        NanoBananaProReq req = buildReq(imageFileId, prompt, outputFormat, aspectRatio);
        NanoBananaProResponse response = waveSpeedManager.nanoBanana2ImageEdited(req);
        if (response == null || response.getData() == null || response.getData().getOutputs() == null) {
            return Collections.emptyList();
        }
        return response.getData().getOutputs();
    }

    /**
     * 执行 NanoBanana 2 提示词类工具，返回输出图 URL 列表。
     *
     * @param imageFileId   参考图 fileId（必填）
     * @param prompt        完整提示词（外层已拼接好 extraDescription）
     * @param outputFormat  输出格式，如 "jpg"、"png"，可为 null 默认 jpeg
     * @param aspectRatio   长宽比，可为 null
     */
    public List<String> nanobanana2Execute(String imageFileId, String prompt, String outputFormat,
                                             String aspectRatio) {
        NanoBananaProReq req = buildReq(imageFileId, prompt, outputFormat, aspectRatio);
        NanoBananaProResponse response = waveSpeedManager.nanoBanana2ImageEdited(req);
        if (response == null || response.getData() == null || response.getData().getOutputs() == null) {
            return Collections.emptyList();
        }
        return response.getData().getOutputs();
    }

    private NanoBananaProReq buildReq(String imageFileId, String prompt, String outputFormat,
                                      String aspectRatio) {
        if (imageFileId == null || imageFileId.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "缺少图片");
        }
        Picture picture = pictureService.getById(imageFileId);
        if (picture == null || picture.getUrl() == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "图片不存在: " + imageFileId);
        }
        NanoBananaProReq req = new NanoBananaProReq();
        req.setPrompt(prompt);
        req.setImages(Collections.singletonList(picture.getUrl()));
        req.setOutput_format(outputFormat != null ? outputFormat : "jpeg");
        req.setAspect_ratio(aspectRatio);
        return req;
    }
}
