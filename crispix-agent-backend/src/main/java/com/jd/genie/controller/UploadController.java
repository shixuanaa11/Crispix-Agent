package com.jd.genie.controller;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.RandomUtil;
import com.jd.genie.common.BaseResponse;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.common.ResultUtils;
import com.jd.genie.config.StorageProperties;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.data.vo.UploadPicVo;
import com.jd.genie.data.vo.WebpUploadVo;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.manager.CosManager;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

/**
 * 图片上传接口（支持本地磁盘与腾讯云 COS 两种存储模式）。
 */
@Slf4j
@RestController
@RequestMapping("/upload")
public class UploadController {

    @Resource
    private PictureService pictureService;

    @Resource
    private CosManager cosManager;

    @Resource
    private StorageProperties storageProperties;

    private static final long MAX_FILE_SIZE = 20 * 1024 * 1024L;
    private static final List<String> ALLOW_SUFFIX = Arrays.asList("png", "jpg", "jpeg", "bmp", "gif", "webp");

    @PostMapping("/image")
    public BaseResponse<UploadPicVo> uploadFile(
            @RequestPart("file") MultipartFile multipartFile,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BusinessException(ErrorCode.NO_LOGIN, "请先登录");
        }

        String fileId = pictureService.uploadPicture(multipartFile, userId);
        UploadPicVo uploadPicVo = new UploadPicVo();
        uploadPicVo.setFileId(fileId);
        return ResultUtils.success(uploadPicVo);
    }

    /**
     * 上传图片（COS 模式下转换为 WebP；local 模式下直接保存至本地存储并返回可访问 URL）。
     * POST /upload/image/webp，请求体 form-data 字段：file
     */
    @PostMapping("/image/webp")
    public BaseResponse<WebpUploadVo> uploadImageAsWebp(@RequestPart("file") MultipartFile multipartFile) {
        if (multipartFile == null || multipartFile.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请选择图片文件");
        }
        if (multipartFile.getSize() > MAX_FILE_SIZE) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件大小不能超过20M");
        }
        String suffix = FileUtil.getSuffix(multipartFile.getOriginalFilename());
        if (suffix == null || !ALLOW_SUFFIX.contains(suffix.toLowerCase())) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "仅支持 png、jpg、jpeg、bmp、gif、webp 格式");
        }

        File tempFile = null;
        try {
            tempFile = File.createTempFile("webp_", "." + suffix);
            multipartFile.transferTo(tempFile);
            String url;
            if (storageProperties != null && storageProperties.isLocalMode()) {
                String relativePath = String.format(
                        "public/%s_%s.%s",
                        DateUtil.formatDate(new Date()),
                        RandomUtil.randomString(16),
                        suffix.toLowerCase());
                url = storageProperties.saveLocalFile(tempFile, relativePath);
            } else {
                url = cosManager.putImageAndConvertToWebp(tempFile);
            }
            WebpUploadVo vo = new WebpUploadVo();
            vo.setUrl(url);
            return ResultUtils.success(vo);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("图片上传失败", e);
            throw new BusinessException(
                    ErrorCode.SYSTEM_ERROR,
                    "图片上传失败: " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
        } finally {
            if (tempFile != null && tempFile.exists()) {
                tempFile.delete();
            }
        }
    }
}
