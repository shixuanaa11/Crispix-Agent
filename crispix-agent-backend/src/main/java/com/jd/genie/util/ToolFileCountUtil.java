package com.jd.genie.util;

import java.util.List;

/**
 * 工具请求中文件数量计算工具（从请求参数中识别 file_ 开头的 fileId 并计数）
 */
public class ToolFileCountUtil {

    private ToolFileCountUtil() {
    }

    /**
     * 计算单图文件数量（适用于参数为 String 类型的单图请求）
     *
     * @param imageFileId 图片文件ID（String类型）
     * @return 文件数量（0或1）
     */
    public static int calculateFileCountFromRequest(String imageFileId) {
        if (imageFileId != null && imageFileId.startsWith("file_")) {
            return 1;
        }
        return 0;
    }

    /**
     * 计算多图文件数量（适用于参数为 List&lt;String&gt; 类型的多图请求）
     *
     * @param imageFileIds 图片文件ID列表
     * @return 文件数量
     */
    public static int calculateFileCountFromRequest(List<String> imageFileIds) {
        if (imageFileIds == null || imageFileIds.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (String fileId : imageFileIds) {
            if (fileId != null && fileId.startsWith("file_")) {
                count++;
            }
        }
        return count;
    }
}
