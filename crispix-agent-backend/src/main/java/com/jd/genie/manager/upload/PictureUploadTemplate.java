package com.jd.genie.manager.upload;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.NumberUtil;
import cn.hutool.core.util.RandomUtil;


import com.jd.genie.common.ErrorCode;
import com.jd.genie.config.CosClientConfig;
import com.jd.genie.exception.BesinessException;
import com.jd.genie.manager.CosManager;
import com.jd.genie.model.response.UploadPictureResult;
import com.qcloud.cos.model.PutObjectResult;
import com.qcloud.cos.model.ciModel.persistence.CIObject;
import com.qcloud.cos.model.ciModel.persistence.ImageInfo;
import com.qcloud.cos.model.ciModel.persistence.ProcessResults;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.util.Date;
import java.util.List;

/**
 * 这个类的作用是封装fileManager的方法，用到了设计模式中的模版方法模式,定义了一个模版
 * 可以理解为service接口的 ...service和...serviceimpl
 * 在fileManager中用到了URL获取和File获取，我们可以把这两个差不多的方式封装成一种
 * URL是用String获取，File是用MultipartFile获取，所以我们可以把这两个方法封装成一个抽象类
 * 这里是只有2个，如果再多的话可以考虑用泛型
 */
@Slf4j
public abstract class PictureUploadTemplate {  
  
    @Resource
    protected CosManager cosManager;
  
    @Resource  
    protected CosClientConfig cosClientConfig;
  
    /**  
     * 模板方法，定义上传流程  
     */  
    public final UploadPictureResult uploadPicture(Object inputSource, String uploadPathPrefix) {
        // 1. 校验图片  
        validPicture(inputSource);  
  
        // 2. 图片上传地址  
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
            // 3. 创建临时文件  

            file = File.createTempFile(uploadPath, "." + fileExtension);
            // 处理文件来源（本地或 RecraftCrispUpscaleURL）
            String uploadType = processFile(inputSource, file);
            String tempFilePath = String.format("%s.%s", uploadPath, fileExtension);
            // 4. 上传图片到对象存储  
            PutObjectResult putObjectResult = cosManager.putPictureObject(tempFilePath, file,uploadType);
            ImageInfo imageInfo = putObjectResult.getCiUploadResult().getOriginalInfo().getImageInfo();
//            List<CIObject> objectList = processResults.getObjectList();
            //            死在这行
            ProcessResults processResults = putObjectResult.getCiUploadResult().getProcessResults();
//           如果图片有处理的结果(压缩什么的)
            if (!(processResults == null)){
//                分为2种，url和文件，如果是url第一种一定是转换格式，如果是file第一种一定是压缩
//             获取处理后的图片对象
//                url
                List<CIObject> objectList = processResults.getObjectList();
                if (uploadType.equals("url")){
                    if (CollUtil.isNotEmpty(objectList)) {
                        // 修正变量命名和逻辑
                        CIObject originalCiObject = objectList.get(0);  // 第一个是原图
                        CIObject thumbnailCiObject = originalCiObject;   // 默认缩略图就是原图
                        
                        // 如果有第二个对象，那才是真正的缩略图
                        if (objectList.size() > 1){
                            thumbnailCiObject = objectList.get(1);
                        }
                        
                        // 封装返回结果：原图作为主图，缩略图作为缩略图
                        return buildResult(originFilename, originalCiObject, thumbnailCiObject, imageInfo);
                    }
                }
                if (uploadType.equals("file")){
                    if (CollUtil.isNotEmpty(objectList)) {
                    //                压缩图
                        CIObject compressedCiObject = objectList.get(0);
                        // 封装压缩图返回结果
                        return buildResult(originFilename, file, tempFilePath, imageInfo, compressedCiObject);
                    }
                }
             }

            // 5. 封装返回结果  
            return buildResult(originFilename, file, tempFilePath, imageInfo);
        } catch (BesinessException e) {
            throw e;
        } catch (Exception e) {  
            log.error("图片上传到对象存储失败", e);  
            throw new BesinessException(ErrorCode.SYSTEM_ERROR, "上传失败");
        } finally {  
            // 6. 清理临时文件  
            deleteTempFile(file);  
        }  
    }

    /**
     * 压缩后的对象
     * @param originFilename 文件名
     * @param compressedCiObject 压缩后的对象
     * @param thumbnailciObject 缩略图
     * @param imageInfo 原图信息，为了加上原图的颜色特意加上
     * @return
     */
    private UploadPictureResult buildResult(String originFilename, CIObject compressedCiObject,CIObject thumbnailciObject,ImageInfo imageInfo) {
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
//        设置原图的颜色
       uploadPictureResult.setPicColor(imageInfo.getAve());

//       设置原图地址
        uploadPictureResult.setUrl(buildCosUrl(compressedCiObject.getKey()));
//        设置缩略图地址
        uploadPictureResult.setThumbnailUrl(buildCosUrl(thumbnailciObject.getKey()));
        return uploadPictureResult;
    }

    private UploadPictureResult buildResult(String originFilename, File file, String uploadPath, ImageInfo imageInfo, CIObject thumbnailciObject) {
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
        //        设置缩略图地址
        uploadPictureResult.setThumbnailUrl(buildCosUrl(thumbnailciObject.getKey()));
        return uploadPictureResult;
    }

    /**  
     * 校验输入源（本地文件或 RecraftCrispUpscaleURL）
     */  
    protected abstract void validPicture(Object inputSource);  
  
    /**  
     * 获取输入源的原始文件名
     */  
    protected abstract String getOriginFilename(Object inputSource);  
  
    /**
     * 处理输入源并生成本地临时文件
     */  
    protected abstract String processFile(Object inputSource, File file) throws Exception;


    /**
     * 封装返回结果
     * @param originFilename 文件名
     * @param file
     * @param uploadPath 路径
     * @param imageInfo 对象存储的文件信息
     * @return
     */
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
     * 规范拼接 COS 访问 URL，避免出现双斜杠（如 https://cos.crispix.fun//...）导致上游或 CDN 连接异常。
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
     * 删除临时文件  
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
