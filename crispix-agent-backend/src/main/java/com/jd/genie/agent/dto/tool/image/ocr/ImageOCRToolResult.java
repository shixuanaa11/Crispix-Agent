package com.jd.genie.agent.dto.tool.image.ocr;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ImageOCRToolResult {
    /**
     * 工具名字
     */
    private String commend;

    /**
     * 内容信息
     */
    private String content;
}
