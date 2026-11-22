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
public class GptQueryReq {
    /**
     * 用户问题
     */
    private String query;

    /**
     * 令牌id
     */
    private String sessionId;

    /**
     * 请求id
     */
    private String requestId;

    /**
     * 项目id
     */
    private String appId;

    /**
     * 判断什么模式（react plan_solve） 0--react 1--plan
     */
    private Integer deepThink;


    /**
     * 前端传入交付物格式：html(网页模式）,docs(文档模式）， table(表格模式）
     */
    private String outputStyle;
    private String traceId;

    /**
     * 用户信息
     */
    private String user;

    /**
     * 上传文件的id
     */
    private List<String> fileId;

    /**
     * 前端指定本次允许使用的工具列表（可选）。
     * - 不传/空：使用系统默认工具集合
     * - 包含 "auto"：视为默认模式（启用全部工具）
     * - 传值：仅启用指定工具（支持：seeddream、gptimage2、nanobanana2）
     */
    private List<String> toolIds;

    /**
     * 前端指定本次消息使用的 skill 列表（可选，元素为 skill_definition.skill_key）。
     * - 不传/空：继承 conversation.initial_skill（会话级默认勾选）
     * - 传值：本条消息使用指定 skill，同时写入 message_session.skill
     */
    private List<String> skillIds;
}
