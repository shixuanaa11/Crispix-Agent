package com.jd.genie.model.req;

import com.jd.genie.model.dto.FileInformation;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.apache.commons.lang3.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Assistant请求
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentRequest {
    /**
     * 请求唯一标识符，用于追踪和日志记录
     * 在整个请求生命周期中保持不变，便于问题排查和监控
     */
    private String requestId;

    /**
     * 项目ID（conversationId / appId）
     *
     * 作用：
     * - 让消息持久化层在写入 message 表时能准确落库 conversation_id
     * - 避免仅靠 sessionId/traceId 进行"弱关联"导致跨项目串数据
     */
    private String appId;

    /**
     * 消息段ID，与 message_session.session_id 对应
     * 用于将 message 表记录关联到正确的消息段
     */
    private String sessionId;
    
    /**
     * 用户 ERP 账号（历史字段，内容与 userId 相同）。
     *
     * @deprecated 请使用 {@link #userId}；保留仅为兼容旧调用方。
     */
    @Deprecated
    private String erp;

    /**
     * 登录用户 ID，用于 L3 画像注入与跨会话偏好。
     * 与 {@link #erp} 语义相同，为 v5.2 规范命名。
     */
    private String userId;
    
    /**
     * 用户查询内容，智能体需要处理的核心问题
     * 作为智能体推理和执行的输入源
     */
    private String query;

    /**
     * 用户上传的附件列表（支持多模态输入）
     */
    List<FileInformation> uploadFiles;

    /**
     * 智能体类型，决定使用哪种智能体架构
     * 3: PLAN_SOLVE (规划-执行模式，适合复杂任务)
     * 5: REACT (推理-行动模式，适合实时交互)
     * 对应 AgentType 枚举值
     */
    private Integer agentType;
    
    /**
     * 基础提示词，用于 REACT 模式智能体的系统提示
     * 定义智能体的基本行为模式和响应风格
     * 当 agentType = 5 时使用
     */
    private String basePrompt;
    
    /**
     * SOP (标准作业程序) 提示词，用于 PLAN_SOLVE 模式
     * 定义智能体的标准化执行流程和规范
     * 当 agentType = 3 时使用
     */
    private String sopPrompt;
    
    /**
     * 是否启用流式响应
     * true: 实时推送处理进度和中间结果
     * false: 等待完整处理完成后返回最终结果
     */
    private Boolean isStream;
    
    /**
     * 历史消息列表，用于多轮对话上下文
     * 包含用户和助手的历史交互记录
     */
    private List<Message> messages;
    
    /**
     * 交付物产出格式，定义最终结果的展示方式
     * html: 网页模式，适合富文本和可视化内容
     * docs: 文档模式，适合结构化文档输出
     * table: 表格模式，适合数据分析和统计结果
     */
    private String outputStyle;

    /**
     * 前端指定本次允许使用的工具列表（可选）。
     * - 不传/空：使用系统默认工具集合
     * - 传值：仅启用指定工具（当前支持：seeddream、gptimage2、nanobanana2）
     */
    private List<String> toolIds;

    /**
     * 前端指定本次消息使用的 skill 列表（可选，元素为 skill_definition.skill_key）。
     * - 不传/空：继承 conversation.initial_skill（会话级默认勾选）
     * - 传值：本条消息使用指定 skill，同时写入 message_session.skill
     */
    private List<String> skillIds;

    /**
     * 消息实体，表示对话中的单条消息
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Message {
        /**
         * 消息角色
         * user: 用户消息
         * assistant: 智能体回复
         * system: 系统消息
         */
        private String role;
        
        /**
         * 消息内容，可以是文本、指令或其他格式
         */
        private String content;
        
        /**
         * 命令代码，用于特殊指令或操作标识
         * 可能用于触发特定的智能体行为或工具调用
         */
        private String commandCode;
        
        /**
         * 用户上传的文件列表
         * 支持多模态输入，如图片、文档等
         */
        private List<FileInformation> uploadFile;
        
        /**
         * 关联的文件列表
         * 可能包含智能体生成的文件或引用的资源
         */
        private List<FileInformation> files;
    }

    /**
     * 获取有效的用户 ID：优先 {@link #userId}，降级 {@link #erp}（历史兼容）。
     */
    public String getEffectiveUserId() {
        if (StringUtils.isNotBlank(userId)) {
            return userId;
        }
        return erp;
    }
}
