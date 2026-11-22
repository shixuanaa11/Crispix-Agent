package com.jd.genie.model.response.tool;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 工具历史中的图片项（fileId + url，用于 inputParams/outputResult 中的 image 数组）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolHistoryImageItem implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private String fileId;
    private String url;
}
