package com.jd.genie.agent.dto;


import com.alibaba.fastjson.annotation.JSONField;
import com.jd.genie.agent.dto.tool.ToolCall;
import com.jd.genie.agent.enums.RoleType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 消息类 - 表示代理系统中的各种消息
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Message {
    private RoleType role;            // 消息角色
    private String content;           // 消息内容
    private List<String> imageUrls;   // 图片URL列表（支持多图）
    private String toolCallId;        // 工具调用ID
    private List<ToolCall> toolCalls; // 工具调用列表
    /**
     * 临时消息标记。
     * 为 {@code true} 时表示该消息是由 Agent 内部自动注入的引导词（如 nextStepPrompt），
     * 下一轮 think 开始前会被自动移除，保证 Memory 中始终只保留一条引导词。
     */
    @Builder.Default
    private boolean ephemeral = false;

    // ──────────────────── v7 P3：offload-L3 内部标记（对齐腾讯 _offloaded / _mmdContextMessage / _mmdInjection） ────────────────────

    /**
     * 已被 offload-L3 摘要替换的标记：true 表示 content 已被 L1 摘要 + result_ref 指针替换，
     * 压缩扫描时跳过，避免重复替换。仅内存标记，不序列化给 LLM。
     */
    @Builder.Default
    @JSONField(serialize = false)
    private boolean offloaded = false;

    /**
     * MMD 上下文注入消息标记（对齐腾讯 _mmdContextMessage）：
     * L3 压缩永不删除此类消息，避免破坏任务画布方向感。
     */
    @Builder.Default
    @JSONField(serialize = false)
    private boolean mmdContextMessage = false;

    /**
     * 历史 MMD 补偿注入消息标记（对齐腾讯 _mmdInjection）：
     * aggressive 头删后注入的历史画布消息，同样受保护永不删。
     */
    @Builder.Default
    @JSONField(serialize = false)
    private boolean mmdInjection = false;

    /**
     * 创建用户消息（单图兼容入口，内部统一转为列表）
     */
    public static Message userMessage(String content, String imageUrl) {
        return Message.builder()
                .role(RoleType.USER)
                .content(content)
                .imageUrls(imageUrl != null ? new ArrayList<>(List.of(imageUrl)) : null)
                .build();
    }

    /**
     * 创建临时引导词消息（ephemeral=true）。
     * 用于 nextStepPrompt 等 Agent 内部引导词，每轮 think 前会被自动清除，
     * Memory 中始终只保留最新的一条，避免重复堆积。
     */
    public static Message ephemeralUserMessage(String content) {
        return Message.builder()
                .role(RoleType.USER)
                .content(content)
                .ephemeral(true)
                .build();
    }

    /**
     * 创建用户消息（多图）；单图场景推荐直接用 userMessage
     */
    public static Message userMessageWithImages(String content, List<String> imageUrls) {
        return Message.builder()
                .role(RoleType.USER)
                .content(content)
                .imageUrls(imageUrls)
                .build();
    }

    /**
     * 创建系统消息
     */
    public static Message systemMessage(String content, String imageUrl) {
        return Message.builder()
                .role(RoleType.SYSTEM)
                .content(content)
                .imageUrls(imageUrl != null ? new ArrayList<>(List.of(imageUrl)) : null)
                .build();
    }

    /**
     * 创建助手消息
     */
    public static Message assistantMessage(String content, String imageUrl) {
        return Message.builder()
                .role(RoleType.ASSISTANT)
                .content(content)
                .imageUrls(imageUrl != null ? new ArrayList<>(List.of(imageUrl)) : null)
                .build();
    }

    /**
     * 创建工具消息
     */
    public static Message toolMessage(String content, String toolCallId, String imageUrl) {
        return Message.builder()
                .role(RoleType.TOOL)
                .content(content)
                .toolCallId(toolCallId)
                .imageUrls(imageUrl != null ? new ArrayList<>(List.of(imageUrl)) : null)
                .build();
    }

    /**
     * 从工具调用创建消息
     */
    public static Message fromToolCalls(String content, List<ToolCall> toolCalls) {
        return Message.builder()
                .role(RoleType.ASSISTANT)
                .content(content)
                .toolCalls(toolCalls)
                .build();
    }

    /**
     * 判断是否有图片
     */
    public boolean hasImages() {
        return imageUrls != null && !imageUrls.isEmpty();
    }

    /**
     * 获取所有图片URL列表
     */
    public List<String> getAllImageUrls() {
        if (imageUrls == null) {
            return new ArrayList<>();
        }
        return new ArrayList<>(imageUrls);
    }
}