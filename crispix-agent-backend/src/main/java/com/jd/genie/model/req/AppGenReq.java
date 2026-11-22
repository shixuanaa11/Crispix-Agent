package com.jd.genie.model.req;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AppGenReq {

    /**
     * 用户问题
     */
    private String query;

    /**
     * 上传文件的id
     */
    private List<String> fileId;

    /**
     * 判断什么模式（react plan_solve） 0--react 1--plan
     */
    private Integer deepThink;

    /**
     * 前端指定本次项目默认允许使用的工具列表（可选）。
     * - 不传/空：使用系统默认工具集合
     * - 包含 "auto"：视为默认模式（启用全部工具）
     * - 传值：仅启用指定工具（支持：seeddream、gptimage2、nanobanana2）
     */
    private List<String> toolIds;

    /**
     * 前端指定本次项目默认使用的 skill 列表（可选，元素为 skill_definition.skill_key）。
     * 写入 conversation.initial_skill，作为会话级默认勾选。
     */
    private List<String> skillIds;

}
