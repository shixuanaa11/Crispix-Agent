package com.jd.genie.manager.upload;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.NumberUtil;
import cn.hutool.core.util.RandomUtil;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.config.CosClientConfig;
import com.jd.genie.config.StorageProperties;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.manager.CosManager;
import com.jd.genie.model.response.UploadPictureResult;
import com.qcloud.cos.model.PutObjectResult;
import com.qcloud.cos.model.ciModel.persistence.CIObject;
import com.qcloud.cos.model.ciModel.persistence.ImageInfo;
import com.qcloud.cos.model.ciModel.persistence.ProcessResults;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Date;
import java.util.List;

/**
 * 图片上传模板方法基类，统一封装校验、临时文件落盘、上传（本地存储或腾讯云 COS）及元信息封装。
 */
@Slf4j
public abstract class PictureUploadTemplate {

    @Resource
    protected CosManager cosManager;

    @Resource
    protected CosClientConfig cosClientConfig;

    @Resource
    protected StorageProperties storageProperties;

    /**
     * 模板方法：定义统一图片上传流程。
     */
    public final UploadPictureResult uploadPicture(Object inputSource, String uploadPathPrefix) {
        validPicture(inputSource);

        String uuid = RandomUtil.randomString(16);
        String originFilename = getOriginFilename(inputSource);
        String uploadFilename = String.format("%s_%s", DateUtil.formatDate(new Date()), uuid);
        String uploadPath = String.format("/%s/%s", uploadPathPrefix, uploadFilename);

        File file = null;
        try {
            String fileExtension = FileUtil.getSuffix(originFilename);
            if (fileExtension == null || fileExtension.isBlank() || fileExtension.length() > 10) {
                fileExtension = "png";
            }

            file = File.createTempFile("crispix_upload_", "." + fileExtension);
            String uploadType = processFile(inputSource, file);
            String targetRelativePath = String.format("%s.%s", uploadPath, fileExtension);

            if (storageProperties != null && storageProperties.isLocalMode()) {
                return uploadToLocalStorage(originFilename, file, targetRelativePath, fileExtension);
            }

            PutObjectResult putObjectResult = cosManager.putPictureObject(targetRelativePath, file, uploadType);
            ImageInfo imageInfo = putObjectResult.getCiUploadResult().getOriginalInfo().getImageInfo();
            ProcessResults processResults = putObjectResult.getCiUploadResult().getProcessResults();

            if (processResults != null) {
                List<CIObject> objectList = processResults.getObjectList();
                if ("url".equals(uploadType) && CollUtil.isNotEmpty(objectList)) {
                    CIObject originalCiObject = objectList.get(0);
                    CIObject thumbnailCiObject = objectList.size() > 1 ? objectList.get(1) : originalCiObject;
                    return buildResult(originFilename, originalCiObject, thumbnailCiObject, imageInfo);
                }
                if ("file".equals(uploadType) && CollUtil.isNotEmpty(objectList)) {
                    CIObject compressedCiObject = objectList.get(0);
                    return buildResult(originFilename, file, targetRelativePath, imageInfo, compressedCiObject);
                }
            }

            return buildResult(originFilename, file, targetRelativePath, imageInfo);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("图片上传失败", e);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "上传失败");
        } finally {
            deleteTempFile(file);
        }
    }

    /**
     * 本地磁盘存储兜底实现（crispix.storage.mode=local），无需开通腾讯云 COS 即可完整运行。
     */
    private UploadPictureResult uploadToLocalStorage(
            String originFilename,
            File file,
            String targetRelativePath,
            String fileExtension) {
        String publicUrl = storageProperties.saveLocalFile(file, targetRelativePath);
        int picWidth = 0;
        int picHeight = 0;
        double picScale = 0.0;
        try {
            BufferedImage bufferedImage = ImageIO.read(file);
            if (bufferedImage != null) {
                picWidth = bufferedImage.getWidth();
                picHeight = bufferedImage.getHeight();
                if (picHeight > 0) {
                    picScale = NumberUtil.round(picWidth * 1.0 / picHeight, 2).doubleValue();
                }
            }
        } catch (Exception e) {
            log.debug("本地图片尺寸读取失败，使用默认尺寸 0x0: {}", originFilename, e);
        }

        UploadPictureResult result = new UploadPictureResult();
        result.setPicName(FileUtil.mainName(originFilename));
        result.setPicWidth(picWidth);
        result.setPicHeight(picHeight);
        result.setPicScale(picScale);
        result.setPicFormat(fileExtension.toLowerCase());
        result.setPicSize(FileUtil.size(file));
        result.setUrl(publicUrl);
        result.setThumbnailUrl(publicUrl);
        return result;
    }

    private UploadPictureResult buildResult(
            String originFilename,
            CIObject compressedCiObject,
            CIObject thumbnailCiObject,
            ImageInfo imageInfo) {
        UploadPictureResult uploadPictureResult = new UploadPictureResult();
        int picWidth = compressedCiObject.getWidth();
        int picHeight = compressedCiObject.getHeight();
        double picScale = NumberUtil.round(picWidth * 1.0 / picHeight, 2).doubleValue();
        uploadPictureResult.setPicName(FileUtil.mainName(originFilename));
        uploadPictureResult.setPicWidth(picWidth);
        uploadPictureResult.setPicHeight(picHeight);
        uploadPictureResult.setPicScale(picScale);
        uploadPictureResult.setPicFormat(compressedCiObject.getFormat());
        uploadPictureResult.setPicSize(compressedCiObject.getSize().longValue());
        uploadPictureResult.setPicColor(imageInfo.getAve());
        uploadPictureResult.setUrl(buildCosUrl(compressedCiObject.getKey()));
        uploadPictureResult.setThumbnailUrl(buildCosUrl(thumbnailCiObject.getKey()));
        return uploadPictureResult;
    }

    private UploadPictureResult buildResult(
            String originFilename,
            File file,
            String uploadPath,
            ImageInfo imageInfo,
            CIObject thumbnailCiObject) {
        UploadPictureResult uploadPictureResult = new UploadPictureResult();
        int picWidth = imageInfo.getWidth();
        int picHeight = imageInfo.getHeight();
        double picScale = NumberUtil.round(picWidth * 1.0 / picHeight, 2).doubleValue();
        uploadPictureResult.setPicName(FileUtil.mainName(originFilename));
        uploadPictureResult.setPicWidth(picWidth);
        uploadPictureResult.setPicHeight(picHeight);
        uploadPictureResult.setPicScale(picScale);
        uploadPictureResult.setPicFormat(imageInfo.getFormat());
        uploadPictureResult.setPicColor(imageInfo.getAve());
        uploadPictureResult.setPicSize(FileUtil.size(file));
        uploadPictureResult.setUrl(buildCosUrl(uploadPath));
        uploadPictureResult.setThumbnailUrl(buildCosUrl(thumbnailCiObject.getKey()));
        return uploadPictureResult;
    }

    /**
     * 校验输入源（本地文件或远程 URL）。
     */
    protected abstract void validPicture(Object inputSource);

    /**
     * 获取输入源的原始文件名。
     */
    protected abstract String getOriginFilename(Object inputSource);

    /**
     * 处理输入源并写入本地临时文件。
     */
    protected abstract String processFile(Object inputSource, File file) throws Exception;

    private UploadPictureResult buildResult(String originFilename, File file, String uploadPath, ImageInfo imageInfo) {
        UploadPictureResult uploadPictureResult = new UploadPictureResult();
        int picWidth = imageInfo.getWidth();
        int picHeight = imageInfo.getHeight();
        double picScale = NumberUtil.round(picWidth * 1.0 / picHeight, 2).doubleValue();
        uploadPictureResult.setPicName(FileUtil.mainName(originFilename));
        uploadPictureResult.setPicWidth(picWidth);
        uploadPictureResult.setPicHeight(picHeight);
        uploadPictureResult.setPicScale(picScale);
        uploadPictureResult.setPicFormat(imageInfo.getFormat());
        uploadPictureResult.setPicSize(FileUtil.size(file));
        uploadPictureResult.setPicColor(imageInfo.getAve());
        uploadPictureResult.setUrl(buildCosUrl(uploadPath));
        uploadPictureResult.setThumbnailUrl(buildCosUrl(uploadPath));
        return uploadPictureResult;
    }

    /**
     * 规范拼接 COS 访问 URL，避免出现双斜杠导致上游或 CDN 连接异常。
     */
    protected String buildCosUrl(String pathOrKey) {
        String host = cosClientConfig.getHost();
        if (host == null) {
            host = "";
        }
        while (host.endsWith("/")) {
            host = host.substring(0, host.length() - 1);
        }
        String normalizedPath = pathOrKey == null ? "" : pathOrKey;
        while (normalizedPath.startsWith("/")) {
            normalizedPath = normalizedPath.substring(1);
        }
        return host + "/" + normalizedPath;
    }

    /**
     * 删除临时文件。
     */
    public void deleteTempFile(File file) {
        if (file == null) {
            return;
        }
        boolean deleteResult = file.delete();
        if (!deleteResult) {
            log.error("file delete error, filepath = {}", file.getAbsolutePath());
        }
    }
}
