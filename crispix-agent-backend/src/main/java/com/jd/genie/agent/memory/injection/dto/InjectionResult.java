package com.jd.genie.agent.memory.injection.dto;

import com.jd.genie.agent.memory.injection.MemoryInjectionFormat;
import org.apache.commons.lang3.StringUtils;

/**
 * ContextInjector 返回值（Memory v5.2 · 占位符注入）。
 *
 * <p>各字段为对应 XML 标签内的<strong>正文</strong>，由 Agent 替换 {@code {{user_persona}}} 等占位符；
 * Executor 等仍可通过 {@link #append()} / {@link #prepend()} 拼接完整块。
 *
 * @author axuan
 * @since 1.0.0
 */
public record InjectionResult(
        /** user-persona 标签内正文 */
        String userPersona,
        /** scene 标签内正文 */
        String scene,
        /** task_state 标签内正文 */
        String taskState,
        /** recalled_memory 标签内正文 */
        String recalledMemory,
        /** session_context 标签内正文 */
        String sessionContext
) {

    /** 空结果常量，五个字段均为空串 */
    public static final InjectionResult EMPTY = new InjectionResult("", "", "", "", "");

    /**
     * 构造注入结果，空值统一转为空串。
     *
     * @param userPersona    用户画像正文；可为 null
     * @param scene          场景正文；可为 null
     * @param taskState      任务状态正文；可为 null
     * @param recalledMemory 召回记忆正文；可为 null
     * @param sessionContext 会话上下文正文；可为 null
     * @return 规范化后的注入结果（null 已转为空串）
     */
    public static InjectionResult of(String userPersona, String scene, String taskState,
                                     String recalledMemory, String sessionContext) {
        return new InjectionResult(
                nullToEmpty(userPersona),
                nullToEmpty(scene),
                nullToEmpty(taskState),
                nullToEmpty(recalledMemory),
                nullToEmpty(sessionContext)
        );
    }

    /**
     * Layer 2：拼接完整 system 注入块（user_persona / scene / task_state）。
     *
     * @return 含顶层标题与 XML 标签的完整文本；无内容时返回空串
     */
    public String append() {
        StringBuilder sb = new StringBuilder();
        MemoryInjectionFormat.appendTaggedSection(sb, MemoryInjectionFormat.H_USER_PERSONA,
                "user_persona", userPersona);
        MemoryInjectionFormat.appendTaggedSection(sb, MemoryInjectionFormat.H_SCENE,
                "scene", scene);
        MemoryInjectionFormat.appendTaggedSection(sb, MemoryInjectionFormat.H_TASK_STATE,
                "task_state", taskState);
        return sb.toString().trim();
    }

    /**
     * Layer 3：拼接完整 user 注入块（recalled_memory / session_context）。
     *
     * @return 含顶层标题与 XML 标签的完整文本；无内容时返回空串
     */
    public String prepend() {
        StringBuilder sb = new StringBuilder();
        MemoryInjectionFormat.appendTaggedSection(sb, MemoryInjectionFormat.H_RECALLED_MEMORY,
                "recalled_memory", recalledMemory);
        MemoryInjectionFormat.appendTaggedSection(sb, MemoryInjectionFormat.H_SESSION_CONTEXT,
                "session_context", sessionContext);
        return sb.toString().trim();
    }

    /**
     * 判断是否包含任意非空字段。
     *
     * @return 任一字段非空白时返回 {@code true}，否则返回 {@code false}
     */
    public boolean hasContent() {
        return StringUtils.isNotBlank(userPersona)
                || StringUtils.isNotBlank(scene)
                || StringUtils.isNotBlank(taskState)
                || StringUtils.isNotBlank(recalledMemory)
                || StringUtils.isNotBlank(sessionContext);
    }

    /**
     * 供 ContextWindowMeter 计入 memory 分量（L1–L3 注入文本，不含 L4 summaryBlock）。
     *
     * @return append 与 prepend 拼接后的计量文本；无内容时返回空串
     */
    public String meteringText() {
        if (!hasContent()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        String appended = append();
        String prepended = prepend();
        if (StringUtils.isNotBlank(appended)) {
            sb.append(appended);
        }
        if (StringUtils.isNotBlank(prepended)) {
            if (!sb.isEmpty()) {
                sb.append("\n");
            }
            sb.append(prepended);
        }
        return sb.toString();
    }

    /**
     * null 转空串。
     *
     * @param value 待转换字符串
     * @return 原值，null 时返回空串
     */
    private static String nullToEmpty(String value) {
        return value != null ? value : "";
    }
}
