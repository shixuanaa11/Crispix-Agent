package com.jd.genie.agent.memory.injection;

import org.apache.commons.lang3.StringUtils;

/**
 * Memory v5.2 注入块 Markdown 标题规范（占位符内正文与 append/prepend 共用）。
 *
 * <p>纯静态工具类，统一注入文本的二级/一级标题与 XML 标签结构。
 *
 * @author axuan
 * @since 1.0.0
 */
public final class MemoryInjectionFormat {

    /** 二级标题：用户画像 */
    public static final String H_USER_PERSONA = "用户画像";
    /** 二级标题：可用场景 */
    public static final String H_SCENE = "可用场景";
    /** 二级标题：任务状态 */
    public static final String H_TASK_STATE = "任务状态";
    /** 二级标题：召回记忆 */
    public static final String H_RECALLED_MEMORY = "召回记忆";
    /** 二级标题：会话上下文 */
    public static final String H_SESSION_CONTEXT = "会话上下文";
    /** 二级标题：当前日期 */
    public static final String H_DATE = "当前日期";
    /** 二级标题：工具执行摘要 */
    public static final String H_TOOL_SUMMARIES = "工具执行摘要";
    /** 二级标题：说明（scene 区块引导语） */
    public static final String H_SCENE_GUIDE = "说明";
    /** 二级标题：索引（scene 区块索引） */
    public static final String H_SCENE_INDEX = "索引";
    /** 二级标题：说明（召回记忆引导语） */
    public static final String H_MEMORY_GUIDE = "说明";
    /** 二级标题：条目（召回记忆正文） */
    public static final String H_MEMORY_ENTRIES = "条目";
    /** 二级标题：进度图（任务状态画布） */
    public static final String H_TASK_PROGRESS = "进度图";
    /** 二级标题：画像叙事 */
    public static final String H_PERSONA_NARRATIVE = "画像叙事";
    /** 二级标题：图片风格 */
    public static final String H_IMAGE_STYLE = "图片风格";
    /** 二级标题：领域背景 */
    public static final String H_DOMAIN = "领域背景";
    /** 二级标题：语言偏好 */
    public static final String H_LANGUAGE = "语言偏好";
    /** 二级标题：输出格式 */
    public static final String H_OUTPUT_FORMAT = "输出格式";
    /** 二级标题：长期指令 */
    public static final String H_CUSTOM_RULES = "长期指令";

    /** 工具类，禁止实例化 */
    private MemoryInjectionFormat() {
    }

    /**
     * 追加二级标题（"## xxx"），并保证标题前有分隔空行。
     *
     * @param sb      目标 StringBuilder，不能为 null
     * @param heading 标题文本；为 null 或空白时忽略
     */
    public static void appendSubHeading(StringBuilder sb, String heading) {
        if (StringUtils.isBlank(heading)) {
            return;
        }
        if (!sb.isEmpty()) {
            sb.append("\n\n");
        }
        sb.append("## ").append(heading.trim()).append("\n");
    }

    /**
     * 追加一级标题（"# xxx"，与 yml 模板 {@code # 召回记忆} 同级）。
     *
     * @param sb      目标 StringBuilder，不能为 null
     * @param heading 标题文本；为 null 或空白时忽略
     */
    public static void appendTopHeading(StringBuilder sb, String heading) {
        if (StringUtils.isBlank(heading)) {
            return;
        }
        if (!sb.isEmpty()) {
            sb.append("\n\n");
        }
        sb.append("# ").append(heading.trim()).append("\n");
    }

    /**
     * 追加一个带外层 XML 标签的完整区块（顶层标题 + {@code <tag>content</tag>}）。
     *
     * @param sb      目标 StringBuilder，不能为 null
     * @param heading 顶层区块标题
     * @param tag     XML 标签名，如 {@code user_persona}
     * @param content 区块正文；为 null 或空白时忽略
     */
    public static void appendTaggedSection(StringBuilder sb, String heading, String tag, String content) {
        if (StringUtils.isBlank(content)) {
            return;
        }
        appendTopHeading(sb, heading);
        sb.append("<").append(tag).append(">\n")
                .append(content.trim())
                .append("\n</").append(tag).append(">\n");
    }

    /**
     * 将原始任务状态正文包装为"进度图"区块。
     *
     * @param raw 任务状态原始正文；为 null 或空白时返回空串
     * @return 包装后的任务状态文本；空输入返回空串
     */
    public static String wrapTaskState(String raw) {
        if (StringUtils.isBlank(raw)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        appendSubHeading(sb, H_TASK_PROGRESS);
        sb.append(raw.trim());
        return sb.toString().trim();
    }
}
