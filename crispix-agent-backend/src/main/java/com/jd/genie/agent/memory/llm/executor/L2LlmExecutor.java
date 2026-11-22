package com.jd.genie.agent.memory.llm.executor;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.memory.llm.MemoryLlmClient;
import com.jd.genie.agent.memory.llm.MemoryLlmTask;
import com.jd.genie.agent.memory.llm.prompt.L2Prompt;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * L2 画布生成 LLM 执行器（对齐腾讯 {@code l2-prompt.ts} 输出契约）。
 *
 * <p>输出：
 * <ul>
 *   <li>{@code file_action}：write（全量重写）或 replace（增量 patch）</li>
 *   <li>{@code mmd_content}：write 模式全量 mmd</li>
 *   <li>{@code replace_blocks}：replace 模式行号 patch 块</li>
 *   <li>{@code node_mapping}：toolCallId → NodeId 映射，用于回填 jsonl node_id</li>
 * </ul>
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class L2LlmExecutor {

    private final MemoryLlmClient memoryLlmClient;

    /**
     * 使用 L2 任务专属模型生成/更新 MMD 画布。
     *
     * @param existingMmd   已有 mmd 内容（带行号），可为 {@code null} 或空白（表示新建）
     * @param entries       待并入的新 offload 条目列表，可为 {@code null}
     * @param recentHistory 近期对话历史，可为 {@code null} 或空白
     * @param currentTurn   当前最新一轮对话，可为 {@code null} 或空白
     * @param taskLabel     当前任务标签，可为 {@code null}
     * @param mmdPrefix     节点 ID 前缀，不能为 {@code null}
     * @param charCount     当前 mmd 字符数，单位：字符
     * @return 解析后的画布生成结果；LLM 不可用或输出无 {@code file_action} 时返回 {@code null}
     */
    public L2Result generate(String existingMmd, List<L2Prompt.NewEntry> entries,
                             String recentHistory, String currentTurn,
                             String taskLabel, String mmdPrefix, int charCount) {
        String prompt = L2Prompt.buildUserPrompt(existingMmd, entries, recentHistory, currentTurn,
                taskLabel, mmdPrefix, charCount);
        String content = memoryLlmClient.ask(MemoryLlmTask.L2, prompt);
        if (StringUtils.isBlank(content)) {
            return null;
        }
        return parse(content);
    }

    /**
     * 使用调用方传入的 LLM 实例生成/更新 MMD 画布。
     *
     * @param llm           目标 LLM 实例，为 {@code null} 时返回 {@code null}
     * @param existingMmd   已有 mmd 内容（带行号），可为 {@code null} 或空白（表示新建）
     * @param entries       待并入的新 offload 条目列表，可为 {@code null}
     * @param recentHistory 近期对话历史，可为 {@code null} 或空白
     * @param currentTurn   当前最新一轮对话，可为 {@code null} 或空白
     * @param taskLabel     当前任务标签，可为 {@code null}
     * @param mmdPrefix     节点 ID 前缀，不能为 {@code null}
     * @param charCount     当前 mmd 字符数，单位：字符
     * @return 解析后的画布生成结果；LLM 不可用或输出无 {@code file_action} 时返回 {@code null}
     */
    public L2Result generate(LLM llm, String existingMmd, List<L2Prompt.NewEntry> entries,
                             String recentHistory, String currentTurn,
                             String taskLabel, String mmdPrefix, int charCount) {
        String prompt = L2Prompt.buildUserPrompt(existingMmd, entries, recentHistory, currentTurn,
                taskLabel, mmdPrefix, charCount);
        String content = memoryLlmClient.ask(llm, prompt);
        if (StringUtils.isBlank(content)) {
            return null;
        }
        return parse(content);
    }

    private L2Result parse(String content) {
        String cleaned = stripCodeFence(content.trim());
        JSONObject json;
        try {
            json = JSON.parseObject(cleaned);
        } catch (Exception e) {
            String inner = extractInnerJson(cleaned);
            if (inner == null) {
                log.debug("[L2LlmExecutor] 无法解析 JSON: {}", StringUtils.abbreviate(content, 200));
                return null;
            }
            try {
                json = JSON.parseObject(inner);
            } catch (Exception e2) {
                log.debug("[L2LlmExecutor] 二次解析失败: {}", e2.getMessage());
                return null;
            }
        }

        L2Result result = new L2Result();
        String action = json.getString("file_action");
        if (StringUtils.isBlank(action)) {
            // 无 action 视为失败
            return null;
        }
        result.fileAction = "write".equalsIgnoreCase(action) ? "write" : "replace";
        result.mmdContent = unwrapMermaid(json.getString("mmd_content"));
        result.replaceBlocks = parseReplaceBlocks(json.getJSONArray("replace_blocks"));
        result.nodeMapping = parseNodeMapping(json.getJSONObject("node_mapping"));
        return result;
    }

    private List<ReplaceBlock> parseReplaceBlocks(JSONArray array) {
        if (array == null || array.isEmpty()) {
            return List.of();
        }
        List<ReplaceBlock> blocks = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            try {
                JSONObject obj = array.getJSONObject(i);
                Integer startLine = obj.getInteger("start_line");
                Integer endLine = obj.getInteger("end_line");
                if (startLine == null || endLine == null) {
                    continue;
                }
                blocks.add(new ReplaceBlock(startLine, endLine, unwrapMermaid(obj.getString("content"))));
            } catch (Exception e) {
                log.debug("[L2LlmExecutor] replace_block 解析失败 idx={}", i);
            }
        }
        return blocks;
    }

    private Map<String, String> parseNodeMapping(JSONObject obj) {
        if (obj == null || obj.isEmpty()) {
            return Map.of();
        }
        Map<String, String> mapping = new LinkedHashMap<>();
        for (String key : obj.keySet()) {
            String value = obj.getString(key);
            if (StringUtils.isNotBlank(value)) {
                mapping.put(key, value.trim());
            }
        }
        return mapping;
    }

    /**
     * 剥掉 {@code ```mermaid ... ```} 代码块包裹（LLM 输出契约要求所有 mmd 内容带代码块）。
     *
     * @param s 可能带代码块包裹的 mmd 内容，为 {@code null} 时返回 {@code null}
     * @return 去除代码块包裹后的 mmd 内容；入参为 {@code null} 时返回 {@code null}
     */
    public static String unwrapMermaid(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        if (t.startsWith("```")) {
            int firstNl = t.indexOf('\n');
            if (firstNl >= 0) {
                t = t.substring(firstNl + 1);
            } else {
                t = "";
            }
        }
        if (t.endsWith("```")) {
            t = t.substring(0, t.length() - 3);
        }
        return t.trim();
    }

    private String stripCodeFence(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        if (t.startsWith("```")) {
            int firstNl = t.indexOf('\n');
            if (firstNl >= 0) {
                t = t.substring(firstNl + 1);
            }
        }
        if (t.endsWith("```")) {
            t = t.substring(0, t.length() - 3);
        }
        return t.trim();
    }

    private String extractInnerJson(String s) {
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return s.substring(start, end + 1);
        }
        return null;
    }

    /**
     * L2 画布生成结果，映射 LLM 输出契约中的四个字段。
     */
    @Data
    public static class L2Result {
        /** 文件操作类型：{@code write}（全量重写）或 {@code replace}（增量 patch） */
        private String fileAction;
        /** write 模式下的全量 mmd 内容，可为 {@code null} */
        private String mmdContent;
        /** replace 模式下的行号 patch 块列表，默认空列表 */
        private List<ReplaceBlock> replaceBlocks = new ArrayList<>();
        /** toolCallId → NodeId 映射，用于回填 jsonl node_id，默认空映射 */
        private Map<String, String> nodeMapping = new LinkedHashMap<>();
    }

    /**
     * replace 模式下行号 patch 块，对应输出契约中的 {@code replace_blocks} 元素。
     */
    @Data
    public static class ReplaceBlock {
        /** 替换起始行号（1 起始，对应 mmd 的 L 标号） */
        private final int startLine;
        /** 替换结束行号（含该行；插入新内容时可为起始行号减 1） */
        private final int endLine;
        /** 替换后的新内容，不含行号前缀 */
        private final String content;

        public ReplaceBlock(int startLine, int endLine, String content) {
            this.startLine = startLine;
            this.endLine = endLine;
            this.content = content;
        }
    }
}
