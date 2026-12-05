package com.jd.genie.manager;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.RandomUtil;
import com.jd.genie.config.CosClientConfig;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.common.ErrorCode;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.exception.CosClientException;
import com.qcloud.cos.model.COSObject;
import com.qcloud.cos.model.GetObjectRequest;
import com.qcloud.cos.model.PutObjectRequest;
import com.qcloud.cos.model.PutObjectResult;
import com.qcloud.cos.model.ciModel.persistence.PicOperations;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 对象存储通用方法类
 */

@Component
@Slf4j
public class CosManager {

    @Resource
    private CosClientConfig cosClientConfig;

    @Resource
    private COSClient cosClient;

    /**
     * 上传对象
     *
     * @param key  唯一键
     * @param file 文件
     */
    public PutObjectResult putObject(String key, File file) {
        PutObjectRequest putObjectRequest = new PutObjectRequest(cosClientConfig.getBucket(), key,
                file);
        return cosClient.putObject(putObjectRequest);
    }

    /**
     * 上传文件到 COS 并返回访问 URL
     *
     * @param key  COS对象键（完整路径）
     * @param file 要上传的文件
     * @return 文件的访问URL，失败返回null
     */
    public String uploadFile(String key, File file) {
        PutObjectResult result = putObject(key, file);
        if (result != null) {
            String url = String.format("%s%s", cosClientConfig.getHost(), key);
            log.info("文件上传到 COS 成功：{} -> {}", file.getName(), url);
            return url;
        } else {
            log.error("文件上传到 COS 失败：{}，返回结果为空", file.getName());
            return null;
        }
    }

    /**
     * 下载对象
     *
     * @param key 唯一键
     */
    public COSObject getObject(String key) {
        GetObjectRequest getObjectRequest = new GetObjectRequest(cosClientConfig.getBucket(), key);
        return cosClient.getObject(getObjectRequest);
    }

    /**
     * 上传对象，并且附带图片信息（解析）
     * 注：腾讯云要开通数据万象
     *
     * @param key  唯一键
     * @param file 文件
     */
    public PutObjectResult putPictureObject(String key, File file,String uploadType) {
        PutObjectRequest putObjectRequest = new PutObjectRequest(cosClientConfig.getBucket(), key, file);
//        获取图片信息，解析
        PicOperations picOperations = new PicOperations();
//        1表示返回图片信息
        picOperations.setIsPicInfo(1);
        // todo: 后续有需要可以加缩略图
//        List<PicOperations.Rule> rules = new ArrayList<>();
//        缩略图处理,仅对>20KB的图片进行处理
//           if (file.length() > 20 * 1024){
//               PicOperations.Rule thumbnailRule = new PicOperations.Rule();
//               String thumbnailKey = FileUtil.mainName(key) + "_thumbnail." + FileUtil.getSuffix(key);
//               thumbnailRule.setFileId(thumbnailKey);
////               要定义在哪个桶里拿
//               thumbnailRule.setBucket(cosClientConfig.getBucket());
//               thumbnailRule.setRule(String.format("imageMogr2/thumbnail/%sx%s>", 256, 256));
//               rules.add(thumbnailRule);
//           }


//        构造处理参数
//        picOperations.setRules(rules);
        putObjectRequest.setPicOperations(picOperations);
        return cosClient.putObject(putObjectRequest);
    }

    /**
     * 上传图片并返回“访问即 WebP”的 URL（无需登录，不落库）。
     * 原图上传到 COS，返回的 URL 带数据万象即时处理参数，访问时实时返回 WebP，避免持久化异步导致的 NoSuchKey。
     *
     * @param imageFile 图片文件（支持常见图片格式）
     * @return 带 imageMogr2/format/webp 参数的完整 URL，访问该 URL 即得到 WebP 内容
     */
    public String putImageAndConvertToWebp(File imageFile) {
        String uuid = RandomUtil.randomString(16);
        String dateStr = DateUtil.format(new Date(), "yyyy-MM-dd");
        String suffix = FileUtil.getSuffix(imageFile.getName());
        if (suffix == null || suffix.isEmpty()) {
            suffix = "jpg";
        }
        String sourceKey = String.format("upload/webp/%s_%s.%s", dateStr, uuid, suffix);

        PutObjectRequest putObjectRequest = new PutObjectRequest(cosClientConfig.getBucket(), sourceKey, imageFile);
        try {
            cosClient.putObject(putObjectRequest);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "图片上传失败: " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
        }
        // 即时处理：访问此 URL 时数据万象实时返回 WebP，无需等待持久化
        String baseUrl = cosClientConfig.getHost() + "/" + sourceKey;
        return baseUrl + "?imageMogr2/format/webp";
    }

    /**
     * 删除对象
     *
     * @param key 文件 key
     */
    public void deleteObject(String key) throws CosClientException {
        cosClient.deleteObject(cosClientConfig.getBucket(), key);
    }


}
