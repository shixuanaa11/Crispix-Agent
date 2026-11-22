package com.jd.genie.agent.memory.injection;

import com.jd.genie.agent.memory.injection.dto.InjectionResult;
import org.apache.commons.lang3.StringUtils;

/**
 * Memory v5.2 占位符替换（React / Planner 等使用占位符注入的 Agent）。
 *
 * <p>v7 P2 起 {@code {{task_state}}} 的来源已切换：{@code tencent_aligned=true} 时
 * 由 {@code ContextInjectorImpl.buildTaskState} 提供 {@code <current_task_context>}（读 mmd 画布），
 * 否则回退旧 MySQL {@code conversation_task_state}。本类只做纯字符串替换，不感知来源。
 *
 * @author axuan
 * @since 1.0.0
 */
public final class MemoryPromptPlaceholders {

    /** 工具类，禁止实例化 */
    private MemoryPromptPlaceholders() {
    }

    /**
     * 替换 system 模板中的占位符（files / user_persona / scene / task_state）。
     *
     * @param template  模板文本；为 null 时按空串处理
     * @param filesStr  files 占位符替换值；为 null 时替换为空串
     * @param injection 注入结果，提供各占位符正文；为 null 时按空结果处理
     * @return 替换占位符后的模板文本
     */
    public static String applySystemPlaceholders(String template, String filesStr, InjectionResult injection) {
        InjectionResult safe = injection != null ? injection : InjectionResult.EMPTY;
        return StringUtils.defaultString(template)
                .replace("{{files}}", StringUtils.defaultString(filesStr))
                .replace("{{user_persona}}", safe.userPersona())
                .replace("{{scene}}", safe.scene())
                .replace("{{task_state}}", safe.taskState());
    }

    /**
     * 替换 next_step 模板中的占位符（files / recalled_memory / session_context）。
     *
     * <p>recalled_memory、session_context 仅做字符串替换，无额外编排；模板块保留契约结构，
     * 内容为空时占位符替换为空字符串。
     *
     * @param template  模板文本；为 null 时按空串处理
     * @param filesStr  files 占位符替换值；为 null 时替换为空串
     * @param injection 注入结果，提供各占位符正文；为 null 时按空结果处理
     * @return 替换占位符后的模板文本
     */
    public static String applyNextStepPlaceholders(String template, String filesStr, InjectionResult injection) {
        InjectionResult safe = injection != null ? injection : InjectionResult.EMPTY;
        return StringUtils.defaultString(template)
                .replace("{{files}}", StringUtils.defaultString(filesStr))
                .replace("{{recalled_memory}}", safe.recalledMemory())
                .replace("{{session_context}}", safe.sessionContext());
    }
}
