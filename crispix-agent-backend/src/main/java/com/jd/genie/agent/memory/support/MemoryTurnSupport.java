package com.jd.genie.agent.memory.support;

import com.jd.genie.agent.agent.BaseAgent;
import com.jd.genie.agent.dto.Memory;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.dto.tool.ToolCall;
import com.jd.genie.agent.enums.RoleType;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 回合收尾辅助：从 Agent Memory 提取本轮工具名等。
 *
 * @author axuan
 * @since 1.0.0
 */
public final class MemoryTurnSupport {

    private MemoryTurnSupport() {
    }

    /**
     * 从 Agent Memory 中按出现顺序去重收集本轮调用的工具名。
     *
     * @param agent 当前 Agent，可为 null
     * @return 去重后的工具名列表；agent 为空或无可调用消息时返回空列表
     */
    public static List<String> collectToolNames(BaseAgent agent) {
        if (agent == null || agent.getMemory() == null || agent.getMemory().getMessages() == null) {
            return List.of();
        }
        Set<String> names = new LinkedHashSet<>();
        for (Message message : agent.getMemory().getMessages()) {
            if (message == null || message.getToolCalls() == null) {
                continue;
            }
            for (ToolCall toolCall : message.getToolCalls()) {
                if (toolCall == null || toolCall.getFunction() == null) {
                    continue;
                }
                String name = toolCall.getFunction().getName();
                if (name != null && !name.isBlank()) {
                    names.add(name);
                }
            }
        }
        return new ArrayList<>(names);
    }

    /**
     * 构建 checkpoint 持久化用的 messages 快照：runtime memory（过滤所有 ephemeral 临时引导消息） + 本轮助手摘要（若尚未写入 memory）。
     */
    public static List<Message> snapshotForCheckpoint(Memory memory, String assistantText) {
        if (memory == null || memory.getMessages() == null) {
            return List.of();
        }
        List<Message> snapshot = new ArrayList<>();
        for (Message msg : memory.getMessages()) {
            if (msg != null && !msg.isEphemeral()) {
                snapshot.add(msg);
            }
        }
        if (StringUtils.isBlank(assistantText)) {
            return snapshot;
        }
        Message last = snapshot.isEmpty() ? null : snapshot.get(snapshot.size() - 1);
        if (last != null && last.getRole() == RoleType.ASSISTANT
                && assistantText.equals(last.getContent())) {
            return snapshot;
        }
        snapshot.add(Message.assistantMessage(assistantText.trim(), null));
        return snapshot;
    }
}
