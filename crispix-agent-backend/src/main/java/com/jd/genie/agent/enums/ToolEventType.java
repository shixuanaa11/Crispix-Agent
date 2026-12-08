package com.jd.genie.agent.enums;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 工具 SSE 事件类型枚举。
 *
 * <p>工具通过 {@link com.jd.genie.agent.dto.tool.ToolOutput} 声明自己需要推送的 SSE 事件类型，
 * ReactImplAgent 据此向前端派发对应类型事件，持久化层根据 {@code subType} 区分产物种类。
 *
 * <p>序列化规则：枚举通过 {@link JsonValue} 注解以 {@code value} 字段（小写字符串）序列化，
 * 确保 SSE JSON 中的 messageType 字段与前端约定的事件类型一致。
 */
public enum ToolEventType {

    /** 基础的工具输出结果 */
    TOOL_RESULT("tool_result"),

    /** 图像生成 / 编辑工具产物（SeedDream、GptImage2、NanoBanana2 等） */
    IMAGE("image"),

    /** 文件读写工具产物（FileTool upload）*/
    FILE("file"),

    /** 图像视觉理解 / OCR 工具产物（ImageOcrTool）*/
    IMAGE_OCR("image_ocr"),

    /** 提示词调优工具产物（PromptOptTool）*/
    PROMPT_OPT("prompt_opt_tool"),

    /**
     * Skill 内容工具产物（SkillReadTool 等）。
     * 前端可据此展示 Skill 加载状态或内容面板。
     */
    SKILL("skill"),

    /**
     * 工具执行状态事件（running / success / failed）。
     * isFinal=false，不入库，仅用于实时状态反馈。
     */
    TOOL_STATUS("tool_status"),

    /**
     * 向用户发起结构化选项确认（Human-in-the-Loop）。
     * 前端据此渲染交互式单选/多选卡片。
     */
    ASK_USER_QUESTION("ask_user_question");

    private final String value;

    ToolEventType(String value) {
        this.value = value;
    }

    /** 返回 SSE 协议中使用的事件类型字符串。 */
    @JsonValue
    public String getValue() {
        return value;
    }

    @Override
    public String toString() {
        return value;
    }

    /** 根据 SSE 事件类型字符串反查枚举，找不到返回 null。 */
    public static ToolEventType fromValue(String value) {
        if (value == null) return null;
        for (ToolEventType t : values()) {
            if (t.value.equals(value)) return t;
        }
        return null;
    }
}
