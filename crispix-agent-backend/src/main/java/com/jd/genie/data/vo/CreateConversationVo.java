package com.jd.genie.data.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreateConversationVo implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 返回的id
     */
    private String appId;

    /**
     * 用户提问消息
     */
    private String query;

    /**
     * 用户智能体模式选择
     */
    private Integer deepthink;

    /**
     * 图片/文件url
     */
    private List<String> url;

    /**
     * 用户创建项目时选择的工具列表（可为空）
     */
    private List<String> toolIds;


}
