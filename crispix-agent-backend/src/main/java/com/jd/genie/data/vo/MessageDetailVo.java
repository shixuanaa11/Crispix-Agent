package com.jd.genie.data.vo;

import com.jd.genie.model.dto.Attachment;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 消息详情响应对象
 * 包含消息基本信息和具体载荷
 * 
 * 【前端使用说明】
 * 1. 根据 messageType 判断消息类型，然后读取对应的 payload 字段
 * 2. messageType 与 payload 对应关系：
 *    - "user"          → userPayload（用户发送的消息）
 *    - "plan"          → planPayload（AI生成的执行计划）
 *    - "plan_thought"  → planThoughtPayload（AI规划时的思考过程）
 *    - "task"          → taskPayload（当前正在执行的任务）
 *    - "task_summary"  → taskSummaryPayload（任务执行总结）
 *    - "tool_thought"  → toolThoughtPayload（AI调用工具前的思考）
 *    - "tool_result"/"file"/"image"/"image_ocr"/"prompt_opt_tool" → toolPayload（工具调用结果）
 *    - "result"        → resultPayload（最终生成结果）
 *
 * @author axuan
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MessageDetailVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    // ==================== 消息基本信息 ====================

    /**
     * 消息唯一ID
     * 用于前端列表渲染的 key，以及消息去重
     */
    private String messageId;

    /**
     * 项目ID（会话ID）
     * 标识该消息属于哪个项目/会话
     */
    private String conversationId;

    /**
     * 消息段ID
     * 同一轮用户问答的所有消息共享同一个 sessionId
     * 可用于将消息按"用户提问-AI回复"分组展示
     */
    private String sessionId;

    /**
     * 段内排序号（从1开始）
     * 用于同一 sessionId 内的消息排序
     * 数字越小越靠前
     */
    private Integer sessionOrder;

    /**
     * 消息角色
     * - "user": 用户消息
     * - "assistant": AI助手消息
     * - "tool": 工具调用消息
     */
    private String role;

    /**
     * Agent类型
     * - 3: PLAN_SOLVE（规划执行模式，适合复杂任务，会先生成计划再执行）
     * - 5: REACT（即时响应模式，边思考边执行）
     */
    private Integer agentType;

    /**
     * 消息类型，决定前端如何渲染该消息
     * 可选值：user / plan / plan_thought / task / task_summary / tool_thought / tool_result / file / image / image_ocr / prompt_opt_tool / result
     */
    private String messageType;

    /**
     * 消息创建时间
     * 格式：ISO 8601（如 2024-01-01T12:00:00）
     */
    private LocalDateTime createdAt;

    /**
     * 通用文本内容（保留字段，目前较少使用）
     * 对于 user 消息建议使用 userPayload.content
     */
    private String content;

    // ==================== 消息载荷（根据 messageType 取对应字段） ====================

    /**
     * 【messageType="plan" 时使用】
     * AI生成的执行计划，包含标题、阶段、步骤等
     */
    private PlanPayload planPayload;

    /**
     * 【messageType="plan_thought" 时使用】
     * AI在规划阶段的思考过程文本
     */
    private ThoughtPayload planThoughtPayload;

    /**
     * 【messageType="task" 时使用】
     * 当前正在执行的任务描述
     */
    private TaskPayload taskPayload;

    /**
     * 【messageType="task_summary" 时使用】
     * 任务执行完成后的总结信息
     */
    private TaskSummaryPayload taskSummaryPayload;

    /**
     * 【messageType="tool_thought" 时使用】
     * AI在调用工具前的思考过程文本
     */
    private ThoughtPayload toolThoughtPayload;

    /**
     * 【messageType="tool_result"/"file"/"image"/"image_ocr"/"prompt_opt_tool" 时使用】
     * 工具调用的结果信息，包含工具名、参数、返回结果等
     */
    private ToolPayload toolPayload;

    /**
     * 【messageType="skill" 时使用】
     * Skill 调用记录，含 skill 名称与正文快照
     */
    private SkillPayload skillPayload;

    /**
     * 【messageType="result" 时使用】
     * AI最终生成的结果，通常是用户问题的最终答案
     */
    private ResultPayload resultPayload;

    /**
     * 【messageType="user" 时使用】
     * 用户发送的消息内容和附件
     */
    private UserPayload userPayload;


    // ==================== 载荷内部类定义 ====================

    /**
     * 用户消息载荷
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserPayload implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 用户输入的文本内容
         */
        private String content;

        /**
         * 用户上传的附件列表（图片/文件）
         * 每个 Attachment 包含 fileId、url、fileName 等信息
         */
        private List<Attachment> attachments;
    }

    /**
     * 计划载荷（Plan类型消息）
     * 展示AI生成的执行计划
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PlanPayload implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 计划标题
         */
        private String title;

        /**
         * 计划阶段（JSON字符串，前端需解析）
         */
        private List<String> stages;

        /**
         * 计划步骤（JSON字符串，前端需解析）
         */
        private List<String> steps;

        /**
         * 各步骤执行状态（JSON字符串，前端需解析）
         * 可用于展示步骤的完成进度
         */
        private List<String> stepStatus;

        /**
         * 计划备注信息
         */
        private String notes;
    }

    /**
     * 思考过程载荷（plan_thought / tool_thought 类型消息通用）
     * 展示AI的思考过程，通常以打字机效果展示
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ThoughtPayload implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 思考过程的文本内容
         * 建议前端以灰色/斜体等样式区分于正式内容
         */
        private String thoughtText;
    }

    /**
     * 任务载荷（Task类型消息）
     * 展示当前正在执行的任务
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TaskPayload implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 当前任务的描述文本
         */
        private String taskText;
    }

    /**
     * 任务总结载荷（TaskSummary类型消息）
     * 展示任务执行完成后的总结
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TaskSummaryPayload implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 任务执行总结文本
         */
        private String taskSummary;

        /**
         * 任务产出的文件列表（JSON字符串，前端需解析）
         */
        private String fileListJson;
    }

    /**
     * 工具调用载荷（tool_result/file/image/image_ocr/prompt_opt_tool 类型消息通用）
     * 展示AI调用工具的过程和结果
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ToolPayload implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 调用的工具名称
         * 如：web_search、image_gen、code_interpreter 等
         */
        private String toolName;

        /** Function Call ID */
        private String callId;

        /** 前端 UI 类型 */
        private String toolType;

        /** 用户友好展示名 */
        private String displayName;

        /** 执行状态：success / failed */
        private String status;

        /** 失败错误信息 */
        private String errorMessage;

        /**
         * 工具调用参数（JSON字符串，前端可按需解析展示）
         */
        private String toolParam;

        /**
         * 工具执行返回的文本结果
         */
        private String toolResultText;

        /**
         * 工具执行返回的结构化数据（JSON字符串，前端需解析）
         */
        private Object resultMap;

        /**
         * 图片类工具返回的图片URL
         * 当 messageType 为 image/image_ocr 时使用
         */
        private String imageUrl;
    }

    /**
     * Skill 调用载荷（skill 类型消息）
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SkillPayload implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /** 被调用的 skill 标识/名称 */
        private String skillKey;

        /** 展示用 skill 名称 */
        private String skillName;

        /** skill 文件正文快照 */
        private String content;

        /** 原始 resultMap（JSON 字符串或对象） */
        private Object resultMap;

        /** skill_read_tool 入参（JSON 字符串） */
        private String skillParam;
    }

    /**
     * 最终结果载荷（Result类型消息）
     * 展示AI对用户问题的最终回答
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ResultPayload implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 最终结果文本（通常为 Markdown 格式，前端需渲染）
         */
        private String resultText;

        /**
         * 结果关联的文件列表（JSON字符串，前端需解析）
         * 如生成的文档、代码文件等
         */
        private String fileListJson;
    }
}

