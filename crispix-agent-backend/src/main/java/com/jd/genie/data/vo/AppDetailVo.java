package com.jd.genie.data.vo;

import com.jd.genie.model.dto.Attachment;
import com.jd.genie.model.dto.ContextBreakdown;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 项目详情响应对象
 * 
 * 【前端使用说明】
 * 1. 进入项目页时调用，返回项目基本信息 + 初始问题 + 历史消息
 * 2. messageSegments 按时间顺序排列，每个 segment 代表一轮"用户提问-AI回复"
 * 3. 根据 initStatus 判断项目状态，决定是否显示加载中等UI
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AppDetailVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 项目唯一ID
     * 用于后续接口调用的项目标识
     */
    private String appId;

    /**
     * 项目标题
     * 可展示在页面顶部或侧边栏
     */
    private String title;

    /**
     * 项目封面图URL
     * 可用于项目列表的缩略图展示
     */
    private String coverImageUrl;

    /**
     * 项目创建时间
     */
    private LocalDateTime createdAt;

    /**
     * 项目最后更新时间
     */
    private LocalDateTime updatedAt;

    /**
     * 项目所属用户ID
     * todo: 之后搞登录注册补充
     */
    private String userId;

    /**
     * 项目初始信息
     * 包含用户创建项目时的初始问题和上传的附件
     */
    private InitInfo init;

    /**
     * 项目执行状态
     * - "NOT_STARTED": 未开始（用户刚创建，AI还未处理）
     * - "RUNNING": 进行中（AI正在处理，可展示loading）
     * - "FINISHED": 已完成（可完整展示历史消息）
     */
    private String initStatus;

    /**
     * 消息段列表（按时间升序排列）
     * 每个 MessageSegments 代表一轮完整的"用户提问 → AI回复"
     * 前端可按 segment 分组展示消息
     */
    private List<MessageSegments> messageSegments;

    /**
     * 上下文窗口用量（最新一条快照），结构与 SSE {@code context_usage} 事件的 resultMap 一致
     * （{@link ContextBreakdown}：含 maxInputTokens / effectiveMaxTokens / totalTokens /
     * ratio / usagePercent / components）。
     * 若会话尚未产生任何计量数据则为 null。
     */
    private ContextBreakdown contextUsage;

    /**
     * 消息段对象
     * 将同一轮对话的所有消息组织在一起
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MessageSegments implements Serializable {

        /**
         * 消息段唯一ID
         * 同一轮对话的所有消息共享此 sessionId
         */
        private String sessionId;

        /**
         * 该段内的消息列表（按 sessionOrder 升序排列）
         * 第一条通常是 messageType="user" 的用户消息
         * 后续是 AI 的各类响应消息（plan/task/tool/result...）
         * 
         * 详见 MessageDetailVo 的字段说明
         */
        private List<MessageDetailVo> messages;

        /**
         * 该轮对话使用的 Agent 类型
         * - 3: PLAN_SOLVE（规划执行模式，会先展示计划再执行）
         * - 5: REACT（即时响应模式，边思考边执行）
         * 
         * 前端可根据此字段调整消息渲染样式
         */
        private Integer agentType;

        /**
         * 该轮 Agent 运行态：RUNNING-执行中；COMPLETED-已完成；FAILED-失败
         */
        private String runStatus;

        /**
         * 回放表最新 seq，Poll 接口 {@code sinceSeq} 基准
         */
        private Integer latestSeq;

        /**
         * 本轮 Agent 请求 ID（traceId）
         */
        private String requestId;
    }

    /**
     * 项目初始信息对象
     * 记录用户创建项目时的输入
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InitInfo implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 用户创建项目时输入的问题/需求描述
         */
        private String query;

        /**
         * 用户上传的文件ID列表（原始存储）
         */
        private List<String> fileIds;

        /**
         * 用户上传的附件详情列表
         * 每个 Attachment 包含 fileId、url、fileName、fileType 等
         * 前端可直接使用 url 展示图片或提供下载
         */
        private List<Attachment> attachments;

        /**
         * 用户创建项目时选择的工具列表（可为空）
         */
        private List<String> toolIds;
    }

}


