package com.jd.genie.agent.context;

import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.enums.RoleType;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * KV-Cache 友好的无状态上下文装配器（Source-of-Truth 与 LLM View 严格分离）。
 *
 * <p>设计原则（对齐 Anthropic Context Engineering / Claude Code / Manus）：
 * <ol>
 *   <li><b>静态 System 前缀</b>：System Prompt 只保留角色定义、工具协议与静态 Skill 目录，
 *       移除每步都变的动态占位符，保证同一轮多步调用中 Prefix KV Cache 100% 命中。</li>
 *   <li><b>不可变 Append-Only 历史</b>：从 {@code Memory} 读取非 ephemeral 历史投影为只读视图，绝不原地篡改持久化消息。</li>
 *   <li><b>末尾 Ephemeral 注入</b>：将动态上下文（文件清单、nextStep 引导）合并为一条
 *       临时尾注发给 LLM，<b>绝不写入 Memory，也绝不持久化到 Checkpoint</b>。</li>
 * </ol>
 */
@Component
public class ContextAssembler {

    /**
     * 构建静态 System Prompt（同轮内字节级不变，保障 Prefix KV Cache 命中）。
     */
    public String buildStaticSystemPrompt(String systemTemplateSnapshot, String skillsPrompt) {
        String base = StringUtils.defaultString(systemTemplateSnapshot)
                .replace("{{files}}", "")
                .replace("{{task_state}}", "")
                .replace("{{user_persona}}", "")
                .replace("{{scene}}", "");

        if (StringUtils.isNotBlank(skillsPrompt)) {
            return base + skillsPrompt;
        }
        return base;
    }

    /**
     * 构建仅发给当前这一次 LLM 请求的临时尾注文本（不落盘、不写入 Memory）。
     */
    public String buildEphemeralTail(String nextStepTemplate,
                                     String filesStr,
                                     boolean includeNextStepPrompt) {
        StringBuilder sb = new StringBuilder();

        if (StringUtils.isNotBlank(filesStr)) {
            sb.append("<session_files>\n").append(filesStr.trim()).append("\n</session_files>\n");
        }
        if (includeNextStepPrompt && StringUtils.isNotBlank(nextStepTemplate)) {
            String renderedNext = nextStepTemplate
                    .replace("{{files}}", "")
                    .replace("{{recalled_memory}}", "")
                    .replace("{{session_context}}", "")
                    .trim();
            if (StringUtils.isNotBlank(renderedNext)) {
                sb.append(renderedNext);
            }
        }
        return sb.toString().trim();
    }

    /**
     * 投影出本次发给 LLM 的完整消息视图（不修改 persistedHistory）。
     */
    public List<Message> assembleMessagesForLlm(List<Message> persistedHistory, String ephemeralTail) {
        if (persistedHistory == null && StringUtils.isBlank(ephemeralTail)) {
            return Collections.emptyList();
        }
        List<Message> view = new ArrayList<>();
        if (persistedHistory != null) {
            for (Message msg : persistedHistory) {
                if (msg != null && !msg.isEphemeral()) {
                    view.add(msg);
                }
            }
        }

        if (StringUtils.isNotBlank(ephemeralTail)) {
            if (!view.isEmpty() && view.get(view.size() - 1).getRole() == RoleType.USER) {
                Message last = view.get(view.size() - 1);
                Message mergedView = Message.builder()
                        .role(RoleType.USER)
                        .content(StringUtils.defaultString(last.getContent()) + "\n\n" + ephemeralTail)
                        .imageUrls(last.getImageUrls())
                        .ephemeral(true)
                        .build();
                view.set(view.size() - 1, mergedView);
            } else {
                view.add(Message.ephemeralUserMessage(ephemeralTail));
            }
        }
        return view;
    }
}
