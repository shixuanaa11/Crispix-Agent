package com.jd.genie.agent.memory.offload;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * offload-L3 压缩结果（对齐后端 l3-helpers.ts 返回结构）。
 *
 * @author axuan
 * @since 1.0.0
 */
@Data
@AllArgsConstructor
public class CompressionResult {

    /** 压缩级别：完全跳过（未达到任何阈值） */
    public static final String LEVEL_SKIPPED = "skipped";
    /** 压缩级别：无需处理（未达到 mild 阈值） */
    public static final String LEVEL_NO_ACTION = "no_action";
    /** 压缩级别：轻度（约 50% 窗口，L1 摘要替换 tool_result） */
    public static final String LEVEL_MILD = "mild";
    /** 压缩级别：激进（约 85%，删最旧整条 + mmd 补偿） */
    public static final String LEVEL_AGGRESSIVE = "aggressive";
    /** 压缩级别：紧急（约 95% 或 stall，头删 + 尾删 + 截断） */
    public static final String LEVEL_EMERGENCY = "emergency";

    /**
     * 实际执行的压缩级别，取值见 {@code LEVEL_* } 常量
     */
    private final String level;

    /**
     * 被替换/删除的消息条数，单位：条
     */
    private final int replacedCount;

    /**
     * aggressive/emergency 后是否仍停滞（无进展，需升级策略）
     */
    private final boolean stalled;

    /**
     * 压缩后预估剩余 token 数（-1 表示未计算）
     */
    private final int remainingTokens;

    /**
     * 构造一个"跳过"结果（压缩级别 skipped，未做任何改动）。
     *
     * @return 跳过结果
     */
    public static CompressionResult skipped() {
        return new CompressionResult(LEVEL_SKIPPED, 0, false, -1);
    }

    /**
     * 构造一个"无需处理"结果（压缩级别 no_action，未做任何改动）。
     *
     * @return 无需处理结果
     */
    public static CompressionResult noAction() {
        return new CompressionResult(LEVEL_NO_ACTION, 0, false, -1);
    }

    /**
     * 构造指定压缩级别的结果。
     *
     * @param level           压缩级别，取值见 {@code LEVEL_* } 常量
     * @param replacedCount   被替换/删除的消息条数，单位：条
     * @param stalled         是否仍停滞（无进展）
     * @param remainingTokens 压缩后剩余 token 数；-1 表示未计算
     * @return 压缩结果
     */
    public static CompressionResult of(String level, int replacedCount, boolean stalled, int remainingTokens) {
        return new CompressionResult(level, replacedCount, stalled, remainingTokens);
    }

    /**
     * 判断是否处于"跳过"级别。
     *
     * @return level 为 skipped 时返回 true
     */
    public boolean isSkipped() {
        return LEVEL_SKIPPED.equals(level);
    }

    /**
     * 判断是否处于"无需处理"级别。
     *
     * @return level 为 no_action 时返回 true
     */
    public boolean isNoAction() {
        return LEVEL_NO_ACTION.equals(level);
    }
}