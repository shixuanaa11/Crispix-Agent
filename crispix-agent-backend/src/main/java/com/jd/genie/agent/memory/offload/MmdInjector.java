package com.jd.genie.agent.memory.offload;

import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * mmd 画布上下文注入器，对齐后端 mmd-injector.ts 的 buildActiveMmdBlock。
 *
 * <p>将当前活跃的 {@code .mmd} 画布内容包装成 {@code <current_task_context>} 块，
 * 供 {@code ContextInjectorImpl} 替换 {@code {{task_state}}} 占位符。
 *
 * <p>仅在 L1.5 已判定（l15Settled=true）且有活跃 mmd 时才注入；
 * 通过指纹判断画布是否变化，避免重复注入相同内容。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MmdInjector {

    private static final Pattern META_PATTERN = Pattern.compile("^%%\\{\\s*(.*?)\\s*\\}%%", Pattern.DOTALL);
    private static final Pattern NODE_ID_PATTERN = Pattern.compile("\\b(\\d+-N\\d+|N\\d+)\\b");

    private final SessionRegistry sessionRegistry;
    private final OffloadStorage offloadStorage;
    private final GenieConfig genieConfig;

    /**
     * 构建 {@code <current_task_context>} 注入块。
     *
     * <p>未判定 L1.5、无活跃 mmd 或内容为空时返回空串；非 force 且指纹未变化时同样返回空串。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @param force       true 时忽略指纹强制注入（如 think 前后变化按理置 true）
     * @return 注入块内容；不满足注入条件时返回空串 ""
     */
    public String buildActiveTaskContext(String workspaceId, String agentName, boolean force) {
        CanvasSessionState state = sessionRegistry.get(workspaceId);
        if (state == null || !state.isL15Settled()) {
            return "";
        }
        String mmdFile = state.getActiveMmdFile();
        if (StringUtils.isBlank(mmdFile)) {
            return "";
        }
        String mmdContent = offloadStorage.readMmd(workspaceId, agentName, mmdFile);
        if (StringUtils.isBlank(mmdContent)) {
            return "";
        }
        String fingerprint = fingerprint(mmdContent);
        if (!force && fingerprint.equals(state.getInjectedMmdFingerprint())) {
            return "";
        }
        state.setInjectedMmdFingerprint(fingerprint);

        String taskGoal = extractTaskGoal(mmdContent);
        int nodeCount = countNodeIds(mmdContent);

        StringBuilder sb = new StringBuilder();
        sb.append("<current_task_context>\n");
        sb.append("以下是当前任务的 mermaid 画布，请结合画布中的已完成节点和待办方向继续推进，不要重复已完成的工作.\n");
        if (StringUtils.isNotBlank(taskGoal)) {
            sb.append("**任务目标:** ").append(taskGoal).append('\n');
        }
        sb.append("**画布文件:** ").append(mmdFile).append('\n');
        if (nodeCount > 0) {
            sb.append("**节点说明:** 画布中每个 node_id 对应 offload.").append(state.getSessionId())
                    .append(".jsonl 中的一条工具调用记录，如需查看某节点完整工具调用与原始结果，请阅读 offload.")
                    .append(state.getSessionId())
                    .append(".jsonl 中对应条目的 result_ref 指向的文件.\n");
        }
        sb.append("```mermaid\n").append(mmdContent).append("\n```\n");
        sb.append("请将画布中标识为 \"doing\" 的节点推进到 \"done\"，并在推进完成后在画布中相应位置做标记.\n");
        sb.append("</current_task_context>");
        return sb.toString();
    }

    /**
     * 从 mmd 元数据块（{@code %%{...}%%}）中提取任务目标。
     *
     * @param mmdContent 画布内容，可为 null
     * @return 任务目标；无元数据块或解析失败时返回空串
     */
    private String extractTaskGoal(String mmdContent) {
        Matcher matcher = META_PATTERN.matcher(mmdContent);
        if (!matcher.find()) {
            return "";
        }
        String meta = matcher.group(1);
        try {
            com.alibaba.fastjson.JSONObject json = com.alibaba.fastjson.JSON.parseObject("{" + meta + "}");
            return StringUtils.defaultString(json.getString("taskGoal"));
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 统计画布中节点 id 的个数（{@code NNN-N\d+} 或 {@code N\d+}）。
     *
     * @param mmdContent 画布内容，可为 null
     * @return 节点 id 个数
     */
    private int countNodeIds(String mmdContent) {
        int count = 0;
        Matcher matcher = NODE_ID_PATTERN.matcher(mmdContent);
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    /**
     * 计算画布内容指纹（长度 + 前 64 字符），用于判断画布是否变化。
     *
     * @param content 画布内容，可为 null
     * @return 指纹字符串
     */
    private String fingerprint(String content) {
        return content.length() + ":" + content.substring(0, Math.min(64, content.length()));
    }
}