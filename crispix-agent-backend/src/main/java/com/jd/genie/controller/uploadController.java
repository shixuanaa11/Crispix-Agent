package com.jd.genie.controller;

import cn.hutool.core.io.FileUtil;
import com.jd.genie.common.BaseResponse;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.common.ResultUtils;
import com.jd.genie.data.vo.UploadPicVo;

import com.jd.genie.data.Service.PictureService;
import com.jd.genie.data.vo.WebpUploadVo;
import com.jd.genie.exception.BesinessException;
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
import java.util.List;

@Slf4j
@RestController
@RequestMapping("/upload")
public class uploadController {

    @Resource
    private PictureService pictureService;

    @Resource
    private CosManager cosManager;

    private static final long MAX_FILE_SIZE = 20 * 1024 * 1024L;
    private static final List<String> ALLOW_SUFFIX = Arrays.asList("png", "jpg", "jpeg", "bmp", "gif", "webp");

    @PostMapping("/image")
    public BaseResponse<UploadPicVo> UploadFile(
            @RequestPart("file") MultipartFile multipartFile,
            HttpServletRequest request) {
        // 获取当前登录用户ID（由AuthInterceptor设置）
        String userId = (String) request.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }

        // 上传图片文件
        String fileId = pictureService.uploadPicture(multipartFile, userId);
        // 构建返回参数
        UploadPicVo uploadPicVo = new UploadPicVo();
        uploadPicVo.setFileId(fileId);
        return ResultUtils.success(uploadPicVo);
    }

    /**
     * 上传图片并转换为 WebP，返回 WebP 访问 URL。无需登录即可使用。
     * POST /upload/image/webp，请求体 form-data 字段：file
     */
    @PostMapping("/image/webp")
    public BaseResponse<WebpUploadVo> uploadImageAsWebp(@RequestPart("file") MultipartFile multipartFile) {
        if (multipartFile == null || multipartFile.isEmpty()) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "请选择图片文件");
        }
        if (multipartFile.getSize() > MAX_FILE_SIZE) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "文件大小不能超过20M");
        }
        String suffix = FileUtil.getSuffix(multipartFile.getOriginalFilename());
        if (suffix == null || !ALLOW_SUFFIX.contains(suffix.toLowerCase())) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "仅支持 png、jpg、jpeg、bmp、gif、webp 格式");
        }

        File tempFile = null;
        try {
            tempFile = File.createTempFile("webp_", "." + suffix);
            multipartFile.transferTo(tempFile);
            String url = cosManager.putImageAndConvertToWebp(tempFile);
            WebpUploadVo vo = new WebpUploadVo();
            vo.setUrl(url);
            return ResultUtils.success(vo);
        } catch (BesinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("图片转 WebP 失败", e);
            throw new BesinessException(ErrorCode.SYSTEM_ERROR, "图片转 WebP 失败: " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
        } finally {
            if (tempFile != null && tempFile.exists()) {
                tempFile.delete();
            }
        }
    }
}
