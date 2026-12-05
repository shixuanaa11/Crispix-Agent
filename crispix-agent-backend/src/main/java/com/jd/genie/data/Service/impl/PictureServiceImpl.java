package com.jd.genie.data.Service.impl;

import com.jd.genie.common.ErrorCode;
import com.jd.genie.data.entity.Picture;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.manager.upload.FilePictureUploadTemplateImpl;
import com.jd.genie.manager.upload.UrlPictureUploadTemplateImpl;
import com.jd.genie.model.dto.Attachment;
import com.jd.genie.model.response.UploadPictureResult;
import com.mybatisflex.spring.service.impl.ServiceImpl;

import com.jd.genie.data.mapper.PictureMapper;
import com.jd.genie.data.Service.PictureService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * 图片 服务层实现。
 *
 * @author axuan
 */
@Service
@Slf4j
public class PictureServiceImpl extends ServiceImpl<PictureMapper, Picture>  implements PictureService{
    @Resource
    private FilePictureUploadTemplateImpl filePictureUploadTemplate;

    @Resource
    private UrlPictureUploadTemplateImpl urlPictureUploadTemplate;


    @Override
    public String uploadPicture(MultipartFile multipartFile, String userId) {
        // 上传图片到对象存储
        UploadPictureResult uploadPictureResult = filePictureUploadTemplate.uploadPicture(multipartFile, userId);
        // 构建文件id
        String fileId = "file_" + UUID.randomUUID().toString().replace("-", "");
        // 转换userId为Long类型
        Long pictureUserId = convertUserIdToLong(userId);
        // 上传到数据库
        Picture picture = Picture.builder()
                .id(fileId)
                .name(uploadPictureResult.getPicName())
                .userId(pictureUserId)
                .url(uploadPictureResult.getUrl())
                .picHeight(uploadPictureResult.getPicHeight())
                .picWidth(uploadPictureResult.getPicWidth())
                .picColor(uploadPictureResult.getPicColor())
                .picSize(uploadPictureResult.getPicSize())
                .picFormat(uploadPictureResult.getPicFormat())
                .picScale(uploadPictureResult.getPicScale())
                .createTime(new Date())
                .updateTime(new Date())
                .build();
        boolean save = this.save(picture);
        if (!save){  // 修复逻辑错误：保存成功时save返回true
            throw new BusinessException(ErrorCode.OPERATION_ERROR,"数据库保存失败");
        }
        

        return fileId;  // 返回保存成功的picture对象
    }

    @Override
    public List<String> getImageUrlsByFileIds(List<String> fileId) {
        List<String> initialImages = new ArrayList<>();
        if (fileId != null && !fileId.isEmpty()) {
            for (String id : fileId) {
                try {
                    Picture picture = this.getById(id);
                    if (picture != null && StringUtils.isNotEmpty(picture.getUrl())) {
                        initialImages.add(picture.getUrl());
                    }
                } catch (NumberFormatException e) {
                    log.warn("Invalid fileId format: {}", id);
                }
            }
        }
        return initialImages;
    }

    @Override
    public List<Picture> getPicturesByFileIds(List<String> fileIds) {
        List<Picture> pictures = new ArrayList<>();
        if (fileIds == null || fileIds.isEmpty()) {
            return pictures;
        }
        
        for (String fileId : fileIds) {
            try {
                Picture picture = this.getById(fileId);
                if (picture != null) {
                    pictures.add(picture);
                }
            } catch (Exception e) {
                log.warn("Failed to get picture by fileId: {}", fileId, e);
            }
        }
        return pictures;
    }

    /**
     * 转换附件列表，将fileId列表转换为Attachment列表，并返回
     */
    @Override
    public List<Attachment> resolveUserAttachmentsByFileIds(List<String> fileIds) {
        if (fileIds.isEmpty()) {
            return new ArrayList<>();
        }
        // 批量查图片信息
        List<Picture> pictures = this.getPicturesByFileIds(fileIds);
        List<Attachment> result = new ArrayList<>();
        pictures.forEach(p -> {
            result.add(Attachment.builder()
                    .fileId(p.getId())
                    .name(p.getName())
                    .type(p.getPicFormat())
                    .size(p.getPicSize())
                    .url(p.getUrl())
                    .build());
        });
        return result;
    }

    @Override
    public String convertImageUrlToFileId(String imageUrl, String userId, String uploadPathPrefix) {
        try {
            // 1. 下载图片并上传到对象存储
            UploadPictureResult uploadResult = urlPictureUploadTemplate.uploadPicture(imageUrl, uploadPathPrefix);

            // 2. 生成fileId
            String fileId = "file_" + UUID.randomUUID().toString().replace("-", "");

            // 3. 保存到picture表
            Long pictureUserId = convertUserIdToLong(userId);

            Picture picture = Picture.builder()
                    .id(fileId)
                    .name(uploadResult.getPicName())
                    .userId(pictureUserId)
                    .url(uploadResult.getUrl())
                    .picHeight(uploadResult.getPicHeight())
                    .picWidth(uploadResult.getPicWidth())
                    .picColor(uploadResult.getPicColor())
                    .picSize(uploadResult.getPicSize())
                    .picFormat(uploadResult.getPicFormat())
                    .picScale(uploadResult.getPicScale())
                    .createTime(new Date())
                    .updateTime(new Date())
                    .build();

            this.save(picture);

            log.info("图片转换成功，外部URL: {}, fileId: {}", imageUrl, fileId);
            return fileId;
        } catch (Exception e) {
            String detail;
            if (e instanceof BusinessException be && be.getDescription() != null && !be.getDescription().isBlank()) {
                detail = be.getDescription();
            } else {
                detail = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            String failMessage = "图片转换失败: " + detail;
            log.error("图片转换失败，外部URL: {}，原因: {}", imageUrl, detail, e);
            throw new BusinessException(failMessage, ErrorCode.OPERATION_ERROR.getCode(), detail);
        }
    }

    @Override
    public List<String> convertImageUrlsToFileIds(List<String> imageUrls, String userId, String uploadPathPrefix) {
        List<String> fileIds = new ArrayList<>();
        if (imageUrls == null) {
            return fileIds;
        }
        for (String rawUrl : imageUrls) {
            for (String url : unpackImageUrls(rawUrl)) {
                String fileId = convertImageUrlToFileId(url, userId, uploadPathPrefix);
                fileIds.add(fileId);
            }
        }
        return fileIds;
    }

    /**
     * 兼容上游 Replicate 等接口有时返回单个 URL、有时返回 JSON 数组字符串（如 ["https://..."]）的情况。
     */
    private List<String> unpackImageUrls(String rawUrl) {
        List<String> urls = new ArrayList<>();
        if (rawUrl == null) {
            return urls;
        }
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty()) {
            return urls;
        }
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            try {
                List<String> parsed = com.alibaba.fastjson.JSON.parseArray(trimmed, String.class);
                if (parsed != null) {
                    for (String item : parsed) {
                        if (item != null && !item.trim().isEmpty()) {
                            urls.add(item.trim());
                        }
                    }
                    return urls;
                }
            } catch (Exception e) {
                log.warn("尝试解析 JSON 数组图片 URL 失败，回退原始值: {}", trimmed);
            }
        }
        urls.add(trimmed);
        return urls;
    }

    /**
     * 将String类型的userId转换为Long类型
     * 注意：这是一个临时方案，如果Picture表的userId字段类型改为VARCHAR，可以移除此方法
     */
    private Long convertUserIdToLong(String userId) {
        try {
            return Long.parseLong(userId);
        } catch (NumberFormatException e) {
            return Math.abs((long) userId.hashCode());
        }
    }

}
