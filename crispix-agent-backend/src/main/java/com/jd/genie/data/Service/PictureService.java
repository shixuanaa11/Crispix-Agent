package com.jd.genie.data.Service;



import com.jd.genie.data.entity.Picture;
import com.jd.genie.model.dto.Attachment;
import com.mybatisflex.core.service.IService;

import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 图片 服务层。
 *
 * @author axuan
 */
public interface PictureService extends IService<Picture> {

    /**
     * 上传图片
     * @param multipartFile 图片文件
     * @param userId 用户ID
     * @return fileId
     */
    String uploadPicture(MultipartFile multipartFile, String userId);

    /**
     * 通过FileId获取图片url
     * @param fileId
     * @return
     */
    List<String> getImageUrlsByFileIds(List<String> fileId);

    /**
     * 通过FileId批量获取图片完整信息
     * @param fileIds 文件ID列表
     * @return 图片对象列表
     */
    List<Picture> getPicturesByFileIds(List<String> fileIds);

    /**
     * json数组转换成附件数组
     * @param fileIds
     * @return
     */
    List<Attachment> resolveUserAttachmentsByFileIds(List<String> fileIds);

    /**
     * 将外部图片URL转换为fileId
     * @param imageUrl 外部图片URL
     * @param userId 用户ID
     * @param uploadPathPrefix 上传路径前缀（如：tool/recraft-crisp-upscale）
     * @return fileId
     */
    String convertImageUrlToFileId(String imageUrl, String userId, String uploadPathPrefix);

    /**
     * 批量将外部图片URL转换为fileId
     * @param imageUrls 外部图片URL列表
     * @param userId 用户ID
     * @param uploadPathPrefix 上传路径前缀
     * @return fileId列表
     */
    List<String> convertImageUrlsToFileIds(List<String> imageUrls, String userId, String uploadPathPrefix);
}
