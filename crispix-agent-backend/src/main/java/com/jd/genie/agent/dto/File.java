package com.jd.genie.agent.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class File {
    /** 全局稳定 ID（file_<uuid32>）。工具产出图经 PictureService.convertImageUrlToFileId 注册后填入。 */
    private String fileId;
    /** COS/OSS 存储主 URL。 */
    private String ossUrl;
    private String fileName;
    private Integer fileSize;
    private String description;
    private Boolean isInternalFile;
    /**
     * 文件类型（如 "png" / "jpg" / "md" / "html"），由工具写入。
     * 用于跨 session 记忆层的类型判断，避免依赖无后缀的 fileName。
     */
    private String fileType;
}
