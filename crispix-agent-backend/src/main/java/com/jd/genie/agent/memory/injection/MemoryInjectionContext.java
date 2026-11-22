package com.jd.genie.agent.memory.injection;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.memory.injection.dto.InjectionResult;

/**
 * 将 {@link InjectionResult} 写入 {@link AgentContext}，供 Meter 与持久化使用。
 *
 * <p>纯静态工具类，仅做赋值与判空，不持有任何状态。
 *
 * @author axuan
 * @since 1.0.0
 */
public final class MemoryInjectionContext {

    /** 工具类，禁止实例化 */
    private MemoryInjectionContext() {
    }

    /**
     * 将注入结果应用到 AgentContext，供后续计量与持久化使用。
     *
     * <p>system 侧写入 {@code append()}、user 侧写入 {@code prepend()}，
     * 空串统一转为 {@code null}；同时清空旧的 {@code prependBlock}，避免叠加。
     *
     * @param context   目标 AgentContext，不能为 null（为 null 时直接忽略）
     * @param injection 注入结果；为 null 时按空结果处理
     */
    public static void apply(AgentContext context, InjectionResult injection) {
        if (context == null) {
            return;
        }
        InjectionResult safe = injection != null ? injection : InjectionResult.EMPTY;
        context.setMemoryInjectionSystemText(emptyToNull(safe.append()));
        context.setMemoryInjectionUserText(emptyToNull(safe.prepend()));
        context.setPrependBlock(null);
    }

    /**
     * 清除 AgentContext 上的注入文本与 prepend 块（会话结束清理）。
     *
     * @param context 目标 AgentContext，不能为 null（为 null 时直接忽略）
     */
    public static void clear(AgentContext context) {
        if (context == null) {
            return;
        }
        context.setMemoryInjectionSystemText(null);
        context.setMemoryInjectionUserText(null);
        context.setPrependBlock(null);
    }

    /**
     * 空串转 {@code null}（空白也视为空），用于拦截注入空文本。
     *
     * @param value 待转换字符串
     * @return 非空非空白时原样返回，否则返回 {@code null}
     */
    private static String emptyToNull(String value) {
        return value != null && !value.isBlank() ? value : null;
    }
}
