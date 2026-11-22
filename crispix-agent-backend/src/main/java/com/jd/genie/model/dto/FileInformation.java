package com.jd.genie.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileInformation {
    /** 全局稳定 ID（file_<uuid32>），由 MultiAgentServiceImpl.convertPictureToFileInformation 填充。 */
    private String fileId;
    private String fileName;
    private String fileDesc;
    /** COS/OSS 存储主 URL。 */
    private String ossUrl;
    private Integer fileSize;
    private String fileType;
}