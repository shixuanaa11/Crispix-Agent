package com.jd.genie.agent.tool;

import java.util.Map;

/**
 * 工具基接口
 */
public interface BaseTool {
    /**
     * 工具名字
     * @return
     */
    String getName();

    /**
     * 工具描述
     * @return
     */
    String getDescription();

    /**
     * 参数结构定义
     * - 告诉 LLM 此工具需要什么参数
     * - 定义参数的类型、约束和必填项
     * - 用于 LLM 生成正确的工具调用格式
     * @return
     */
    Map<String, Object> toParams();

    /**
     * 工具执行
     * @param input
     * @return
     */
    Object execute(Object input);

    /**
     * 工具产物类型，与 ToolEventType 枚举值及产物 SSE messageType 对齐。
     * 用于 tool_status.toolType 字段，前端据此选择 UI 骨架屏。
     * 默认为 "tool_result"（通用文本结果），各工具按需覆盖。
     */
    default String getToolType() {
        return "tool_result";
    }

    /**
     * 用户友好显示名称，用于 tool_status.displayName。
     * 默认返回工具名称本身，各工具按需覆盖。
     */
    default String getDisplayName() {
        return getName();
    }
}