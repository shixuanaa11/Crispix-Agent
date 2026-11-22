package com.jd.genie.agent.memory.write;

import com.jd.genie.agent.memory.dto.ToolPair;

import java.util.List;

/**
 * MemoryWriter 空实现：记忆写能力全部关闭时使用。
 */
public class NoOpMemoryWriter implements MemoryWriter {

    @Override
    public void captureToolResult(ToolPair pair) {
    }

    @Override
    public void captureArtifact(ArtifactCapture capture) {
    }

    @Override
    public void flushOffloadPending() {
    }

    @Override
    public void finishTurn(TurnFinishCommand command) {
    }

    @Override
    public void finishTurn(String userQuery, String assistantText, List<String> toolNames, int turnIndex) {
    }
}
