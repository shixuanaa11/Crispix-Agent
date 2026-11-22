package com.jd.genie.agent.memory.write;

import com.jd.genie.agent.memory.dto.ToolPair;

import java.util.List;

/**
 * 记忆写路径：捕获轮次/工具/产物，并调度 L4 History + v5 Structured 收尾。
 *
 * @author axuan
 * @since 1.0.0
 */
public interface MemoryWriter {

    /**
     * 捕获工具调用/结果对，写入 offload 缓冲。
     *
     * @param pair 工具调用对，不能为 null
     */
    void captureToolResult(ToolPair pair);

    /**
     * 捕获媒体产物元数据。
     *
     * @param capture 产物捕获参数，不能为 null
     */
    void captureArtifact(ArtifactCapture capture);

    /** 冲刷 offload 待处理数据（摘要触发判定 + 落盘）。 */
    void flushOffloadPending();

    /**
     * 回合统一收尾：History append + Structured finishTurn + L1/L2/L3 抽取。
     *
     * @param command 回合收尾命令，不能为 null
     */
    void finishTurn(TurnFinishCommand command);

    /**
     * 回合收尾（旧版）。
     *
     * @deprecated 使用 {@link #finishTurn(TurnFinishCommand)}
     */
    @Deprecated
    void finishTurn(String userQuery, String assistantText, List<String> toolNames, int turnIndex);
}
