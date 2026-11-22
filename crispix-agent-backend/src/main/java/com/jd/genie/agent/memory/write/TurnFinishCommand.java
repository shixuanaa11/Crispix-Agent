package com.jd.genie.agent.memory.write;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.File;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.llm.LLM;
import lombok.Builder;

import java.util.Collections;
import java.util.List;

/**
 * 回合统一收尾命令：L4 History 追加 + v5 Structured 落盘/抽取。
 *
 * @author axuan
 * @since 1.0.0
 */
@Builder
public record TurnFinishCommand(
        /** 对话 ID，即 appId */
        String conversationId,
        /** 用户本轮提问 */
        String userQuery,
        /** 助手本轮回复 */
        String assistantText,
        /** 本轮调用的工具名列表，为 null 时默认空列表 */
        List<String> toolNames,
        /** 本轮产出的文件列表，为 null 时默认空列表 */
        List<File> productFiles,
        /** 轮次序号（0-based） */
        int turnIndex,
        /** 关联的 LLM 实例 */
        LLM llm,
        /** 当前 Agent 上下文，用于取 userId 作为 core 隔离键 */
        AgentContext agentContext,
        /** 本轮结束时的 runtime messages[]，供 short-term checkpoint 持久化；为 null 时不写 checkpoint */
        List<Message> runtimeMessages
) {
    public TurnFinishCommand {
        toolNames = toolNames != null ? toolNames : Collections.emptyList();
        productFiles = productFiles != null ? productFiles : Collections.emptyList();
        runtimeMessages = runtimeMessages != null ? runtimeMessages : Collections.emptyList();
    }
}
