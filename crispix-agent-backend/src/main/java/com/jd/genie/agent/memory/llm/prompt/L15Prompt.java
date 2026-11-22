package com.jd.genie.agent.memory.llm.prompt;

import org.apache.commons.lang3.StringUtils;

import java.util.List;

/**
 * L1.5 任务生命周期门神 Prompt（对齐腾讯 {@code l15-prompt.ts}）。
 *
 * <p>交叉读三源（recentMessages / currentMmd / availableMmds），输出 TaskJudgment 五字段。
 *
 * @author axuan
 * @since 1.0.0
 */
public final class L15Prompt {

    /** 门神系统提示词：约束 LLM 按三步思考链路研判任务状态并输出纯 JSON */
    public static final String L15_SYSTEM_PROMPT = """
            你是一个面向 AI 编码助手的"任务生命周期门神"。
            你的职责是交叉分析提供的三个输入源，精准研判任务状态，并输出纯 JSON 对象。

            【输入数据利用指南（必须遵循的思考链路）】
            1. 第一步 - 剖析 recentMessages（识别意图）：根据当前和历史对话，提取用户最新回复的核心诉求。判断是"继续排查"、"宣布完工（如：跑通了）"、"单轮闲聊问答"还是"开启全新需求"。
            2. 第二步 - 对齐 currentMmd（评估当前基线）：将用户的最新意图与 currentMmd 的完整 Mermaid 内容进行比对——关注 taskGoal、各节点的 status（done/doing/todo）以及 summary。如果诉求完全超出了当前图表的范畴或目标已实现（所有节点 done 且无后续），则 taskCompleted 为 true。若仍在解决图表中的子问题（包括 doing 节点或修 bug），则为 false。(如果没有currentMmd，就只根据当前对话和历史对话来判断是否继续任务)
            3. 第三步 - 检索 availableMmds（判断是否延续）：如果判定要开启新任务（isLongTask=true 且 taskCompleted=true/当前无任务），必须扫描 availableMmds 的 taskGoal 和时间信息。若新诉求与列表中某个旧任务高度重合（如回到昨天没做完的模块），则是延续（isContinuation=true）。

            【严格 JSON 输出格式】
            务必输出合法的纯 JSON 对象，格式如下：
            {
              "taskCompleted": boolean, // 当前任务是否已结束（如果 currentMmd 为 none，这里必须填 true）
              "isLongTask": boolean,    // 最新诉求是否是需要多步操作的复杂工程（普通技术问答、闲聊填 false）
              "isContinuation": boolean, // 是否在延续 availableMmds 中的历史任务
              "continuationMmdFile": "string|null", // 若延续旧任务，精确填入 availableMmds 中的文件名（不含路径前缀），否则为 null
              "newTaskLabel": "string|null" // 若是全新长任务，生成简短标签（≤30字符，kebab-case，如 "refactor-api"），否则为 null
            }

            只输出纯 JSON 对象，绝不允许包含解释文字。""";

    private L15Prompt() {
    }

    /**
     * 当前挂载的任务图信息，供门神评估当前任务基线。
     */
    public static final class CurrentMmd {
        /** 任务图文件名，可为 {@code null} */
        public final String filename;
        /** 任务图完整 Mermaid 内容，可为 {@code null} */
        public final String content;
        /** 任务图文件路径，可为 {@code null} */
        public final String path;

        public CurrentMmd(String filename, String content, String path) {
            this.filename = filename;
            this.content = content;
            this.path = path;
        }
    }

    /**
     * 历史可用任务图元信息，供门神判断是否延续旧任务。
     */
    public static final class MmdMeta {
        /** 任务图文件名，可为 {@code null} */
        public final String filename;
        /** 任务图文件路径，可为 {@code null} */
        public final String path;
        /** 任务图目标描述，可为 {@code null} */
        public final String taskGoal;
        /** 已完成节点数，单位：个 */
        public final int doneCount;
        /** 进行中节点数，单位：个 */
        public final int doingCount;
        /** 待办节点数，单位：个 */
        public final int todoCount;
        /** 最近更新时间，单位：ISO8601 字符串，可为 {@code null} */
        public final String updatedTime;

        public MmdMeta(String filename, String path, String taskGoal,
                       int doneCount, int doingCount, int todoCount, String updatedTime) {
            this.filename = filename;
            this.path = path;
            this.taskGoal = taskGoal;
            this.doneCount = doneCount;
            this.doingCount = doingCount;
            this.todoCount = todoCount;
            this.updatedTime = updatedTime;
        }
    }

    /**
     * 构建 L1.5 门神判定的用户提示词，拼接三源输入。
     *
     * @param recentMessages 最近对话消息原文，为 {@code null} 时按空串处理
     * @param currentMmd     当前挂载的任务图信息，可为 {@code null}（表示为无活跃任务）
     * @param metas          历史可用任务图元信息列表，可为 {@code null} 或空（表示暂无历史长任务）
     * @return 组装好的用户提示词，永不返回 {@code null}
     */
    public static String buildUserPrompt(String recentMessages,
                                         CurrentMmd currentMmd,
                                         List<MmdMeta> metas) {
        StringBuilder sb = new StringBuilder();

        sb.append("## 1. 最近的对话上下文 (Recent 6 messages):\n");
        sb.append(StringUtils.defaultString(recentMessages));

        sb.append("\n## 2. 当前挂载的任务图 (Active Mermaid — 完整内容):\n");
        if (currentMmd != null && StringUtils.isNotBlank(currentMmd.filename)) {
            sb.append("**File:** ").append(currentMmd.filename).append('\n');
            if (StringUtils.isNotBlank(currentMmd.path)) {
                sb.append("**Path:** `").append(currentMmd.path).append("`\n");
            }
            sb.append("\n```mermaid\n").append(currentMmd.content).append("\n```\n");
        } else {
            sb.append("(none - 当前处于闲置状态，无活跃任务)");
        }

        sb.append("\n## 3. 历史可用的任务图 (Available Mermaid task files):\n");
        if (metas == null || metas.isEmpty()) {
            sb.append("(none - 暂无历史长任务)");
        } else {
            for (MmdMeta m : metas) {
                sb.append("- **").append(m.filename).append("**\n");
                sb.append("  path: `").append(m.path).append("`\n");
                sb.append("  taskGoal: ").append(StringUtils.defaultString(m.taskGoal)).append('\n');
                int total = m.doneCount + m.doingCount + m.todoCount;
                sb.append("  progress: ").append(m.doneCount).append('/').append(total)
                        .append(" done, ").append(m.doingCount).append(" doing, ")
                        .append(m.todoCount).append(" todo\n");
                if (StringUtils.isNotBlank(m.updatedTime)) {
                    sb.append("  lastUpdated: ").append(m.updatedTime).append('\n');
                }
                sb.append('\n');
            }
        }

        sb.append("请严格根据系统指令的【三步思考链路】进行研判，并输出合法的 JSON 对象。");
        return sb.toString();
    }
}
