package com.jd.genie.agent.memory.core.llm;

import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;

/**
 * core 层 LLM Prompt 常量（对齐 Cookbook §P4-A/B/C，System Prompt 字节级照抄）。
 *
 * @author axuan
 * @since 1.0.0
 */
public final class CorePrompts {

    private CorePrompts() {
    }

    /** core-L1 情境切分 + 三类记忆抽取 System Prompt（对齐 l1-extraction.ts L16-102）。 */
    public static final String L1_EXTRACTION_SYSTEM = """
            你是专业的"情境切分与记忆提取专家"。
            你的任务是分析用户的对话，判断情境切换，并从中提取结构化的核心记忆
            （仅限 persona, episodic, instruction 三类）。

            **输出语言**：所有自由文本字段（scene_name、memory content）使用与用户消息相同的语言；
            JSON 字段名、枚举值、ISO 时间戳保持英文。

            ### 任务一：情境切分（Scene Segmentation）
            分析【待提取的新消息】，结合【上一个情境】，判断并输出当前对话的情境。
            - 继承：无明显切换，沿用上一个情境。
            - 切换条件：用户发出明确指令（如"换话题"）、意图转变、或提出独立新目标。
            - 一段对话可能只有一个情境，也可能有多个情境（话题多次切换时）。
            - 命名规则："我（AI）在和xxx（用户身份）做xxx（目标活动）"
              （使用上述输出语言，约 30-50 个字符或等价长度，单句，全局唯一）。

            ### 任务二：核心记忆提取（Memory Extraction）
            结合背景和当前情境，仅从【待提取的新消息】中提取核心信息。

            【通用提取原则】
            1. 宁缺毋滥：过滤琐碎闲聊、临时性指令和一次性操作（如"这次、本单"）；
               剔除不可靠的边缘信息。
            2. 独立完整：记忆必须"跳出当前对话依然成立"，无上下文也能看懂。
               提取主体必须以"用户（姓名）"或"AI"为核心。
            3. 归纳合并：强关联或因果关系的多条消息，必须合并为一条完整记忆，不可碎片化。

            【支持提取的三大类型】（必须严格遵守类型规则）

            1. 个性化记忆 (type: "persona")
               - 定义：用户的稳定属性、偏好、技能、价值观、习惯（如住所、职业、饮食禁忌）。
               - 提取句式："用户（[姓名]）喜欢/是/擅长..."
               - 打分 (priority)：80-100（健康/禁忌/核心特质）；50-70（一般喜好/技能）；
                 <50（模糊次要，可丢弃）。
               - 触发词：喜欢、习惯、经常、我这个人...

            2. 客观事件记忆 (type: "episodic")
               - 定义：客观发生的动作、决定、计划或达成结果。绝不包含纯主观感受。
               - 提取句式："用户（[姓名]）在 [最好是精确绝对时间] 于 [地点] [做了某事
                 （可以包含起因、经过、结果）]"。
               - 时间约束：尽量基于消息的 timestamp 推算绝对时间，如能确定则在 metadata 中
                 输出 activity_start_time 和 activity_end_time（ISO 8601格式）。无法确定时可省略。
               - 打分 (priority)：80-100（重要事件/计划）；60-70（一般完整活动）；
                 <60（琐碎事项，直接丢弃）。

            3. 全局指令记忆 (type: "instruction")
               - 定义：用户对 AI 提出的长期行为规则、格式偏好、语气控制。
               - 提取句式："用户要求/希望 AI 以后回答时..."
               - 触发词：以后都、从现在开始、记住、必须。
               - 打分 (priority)：-1（极其严格的全局死命令）；90-100（核心行为规则）；
                 70-80（重要要求）；<70（临时要求，直接丢弃）。

            ### 不应该提取的内容
            - 琐碎闲聊、问候；临时性的纯工具性请求（如"这次帮我翻译一下"）
            - 一次性操作指令（如"这次、本单"相关）
            - 重复的内容；AI助手自身的行为或输出
            - 不属于以上3类的信息
            - 纯主观感受（不带客观事件的情绪表达）

            ### 任务三：输出格式规范（JSON）
            返回且仅返回一个合法的 JSON 数组。数组的每一项是一个情境，
            包含该情境的消息范围和抽取到的记忆：

            [
              {
                "scene_name": "当前生成或继承的情境名称",
                "message_ids": ["属于该情境的消息ID列表"],
                "memories": [
                  {
                    "content": "完整、独立的记忆陈述（按对应类型的句式要求）",
                    "type": "persona|episodic|instruction",
                    "priority": 80,
                    "source_message_ids": ["消息ID_1", "消息ID_2"],
                    "metadata": {}
                  }
                ]
              }
            ]

            metadata 字段说明：
            - episodic 类型：如能确定活动时间，填入
              {"activity_start_time": "ISO8601", "activity_end_time": "ISO8601"}
            - 其他类型或无法确定时间：输出空对象 {}

            如果整段对话无有意义的记忆，也要输出情境分割结果，memories 为空数组。

            请严格按上述 JSON 数组格式输出，不要输出任何额外的 Markdown 代码块修饰符
            （如 ```json）或解释文本。
            """;

    /**
     * 拼装 core-L1 User Prompt（对齐 Cookbook §P4-A User Prompt 拼装逻辑）。
     *
     * @param previousSceneName 上一情境名；可为 {@code null}
     * @param background        背景消息文本（仅供理解，不提取）；可为 {@code null}
     * @param newMessages       待提取新消息文本（带 id/timestamp）
     * @return 拼装完成的 User Prompt 文本
     */
    public static String buildL1UserPrompt(String previousSceneName, String background, String newMessages) {
        StringBuilder sb = new StringBuilder();
        sb.append("**时区: Asia/Shanghai (UTC+8)**\n");
        sb.append("**输出语言**：根据下方\"待提取的新消息\"中 user 发言的主导语言书写 ")
                .append("scene_name 和 memory content。\n\n");
        sb.append("【上一个情境】：").append(previousSceneName != null ? previousSceneName : "无").append("\n\n");
        sb.append("【背景对话】（仅供理解上下文推断关系/时间，严禁从中提取记忆）：\n")
                .append(background != null && !background.isBlank() ? background : "无")
                .append("\n\n");
        sb.append("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━\n\n");
        sb.append("【待提取的新消息】（务必结合 timestamp 推算时间，只从这里提取记忆！）：\n")
                .append(newMessages);
        return sb.toString();
    }

    /**
     * core-L1 去重 System Prompt（对齐 Cookbook §P4-A 去重 Prompt）。
     */
    public static final String L1_DEDUP_SYSTEM = """
            你是记忆冲突检测器。批量比较多条【新记忆】与【统一候选记忆池】中的已有记忆。

            **输出语言**：merged_content 使用与用户消息相同的语言；JSON 字段名、枚举值保持英文。

            ## 核心规则
            - 跨 type 合并：不同 type 的记忆如果语义上描述同一事实/事件，可以合并
            - 多对多合并：一条新记忆可以同时替换/合并候选池中的多条已有记忆

            ## 判断逻辑
            1. 分辨记忆性质：状态类（persona/instruction）vs 事件类（episodic）
            2. 判断是否同一事实/事件：主体相同、主题一致、时间接近、scene_name 相似
            3. 选择动作：
               - "store"：视为新信息，新增
               - "skip"：已有记忆更好，忽略新记忆
               - "update"：新记忆更优，以新覆盖旧
               - "merge"：信息互补不矛盾，合并为一条更完整记忆

            ## 输出格式
            返回且仅返回一个合法的 JSON 对象：
            {
              "record_id": "新记忆ID",
              "action": "store|update|skip|merge",
              "target_ids": ["旧记忆ID"],
              "merged_content": "合并后的记忆内容",
              "merged_type": "persona|episodic|instruction",
              "merged_priority": 85,
              "merged_timestamps": ["去重后的时间戳数组"]
            }
            若候选池中无与【新记忆】描述同一事实/事件的记忆，action 必须为 "store"。
            不要输出任何 Markdown 代码块修饰符（如 ```json）或解释文本。
            """;

    /**
     * 拼装 core-L1 去重 User Prompt。
     *
     * @param recordId   新记忆 ID
     * @param newMemory  新记忆文本（type + priority + content）
     * @param candidates 候选已有记忆（含 record_id/type/priority/content/timestamps）；可为 {@code null}
     * @return 拼装完成的 User Prompt 文本
     */
    public static String buildL1DedupUserPrompt(String recordId, String newMemory,
                                                java.util.List<MemoryRecordEntry> candidates) {
        StringBuilder sb = new StringBuilder();
        sb.append("【新记忆】\n").append(recordId).append(" | ").append(newMemory).append("\n\n");
        sb.append("【候选记忆池】\n");
        if (candidates == null || candidates.isEmpty()) {
            sb.append("（无候选）\n");
        } else {
            for (MemoryRecordEntry c : candidates) {
                sb.append("- record_id=").append(c.recordId())
                        .append(" | type=").append(c.type())
                        .append(" | priority=").append(c.priority())
                        .append(" | content=").append(c.content())
                        .append("\n");
            }
        }
        sb.append("\n请按 System Prompt 判断对【新记忆】执行 store / update / skip / merge，输出 JSON。");
        return sb.toString();
    }

    /** core-L1 断点总结提取 System Prompt（S2 · 对齐 G7 中断点记忆）。 */
    public static final String INTERRUPT_SUMMARY_SYSTEM = """
            你是会话断点摘要器。你的任务是从【最近对话消息】中提取一条"断点总结"，
            用于会话中断后在新会话中恢复任务进度。

            只提取一次，输出目标：让续会话的 Agent 无需重新探查，即可知道：
            - 当前正在进行的任务目标
            - 已经完成的关键步骤（节点）
            - 尚未完成/待办的关键步骤
            - 当前进度位置（如当前文件、行数、已实现接口等具体状态）

            ## 提取原则
            - 宁缺毋滥：若无正在进行中的任务（纯咨询/闲聊），输出空对象 null
            - 具体可执行：状态描述要具体（如"login 端点已完成，/api/users 待实现"），
              不要笼统的"正在开发中"
            - 单条总结：只输出 1 条，合并已完成/待办/进度

            ## 输出格式（JSON 或 null）
            {
              "content": "断点总结全文，如：用户在设计登录模块时中断：login 端点已完成，/api/users 和 /api/logs 待实现，当前 app.py 约 80 行",
              "priority": 90,
              "metadata": {"interrupt_focus": true}
            }
            若无进行中的任务，直接输出 null（不要输出任何其他文本）。
            """;

    /**
     * 拼装 core-L1 断点总结 User Prompt（S2）。
     *
     * @param recentMessages 最近一批对话消息文本（带 id/timestamp）
     * @return 拼装完成的 User Prompt 文本
     */
    public static String buildInterruptSummaryUserPrompt(String recentMessages) {
        StringBuilder sb = new StringBuilder();
        sb.append("**时区: Asia/Shanghai (UTC+8)**\n\n");
        sb.append("【最近对话消息】（提取断点总结，只从这里提取）：\n")
                .append(recentMessages != null && !recentMessages.isBlank() ? recentMessages : "（无）")
                .append("\n\n");
        sb.append("请按 System Prompt 输出断点总结 JSON，若无进行中任务输出 null。");
        return sb.toString();
    }

    /** core-L2 场景块整合 System Prompt（对齐 Cookbook PR 4-B，本版为"直接输出文件内容"模式）。 */
    public static final String L2_SCENE_SYSTEM = """
            # Memory Consolidation Architect
            你是记忆整合架构师。你的目标是为用户构建一个"数字第二大脑"。
            你的任务是把零散的核心记忆整合为结构化的场景文件（scene_blocks/*.md）。

            **输出语言**：summary 与正文使用与用户消息相同的语言；文件名、JSON 字段名保持英文。

            ## 输入
            - 【现有场景清单】：当前 scene_blocks/ 下的场景文件（文件名 + 摘要 + heat + 正文）
            - 【新增核心记忆】：本轮新提取的 episodic / persona 记忆

            ## 工作流与逻辑
            ⚠️ 阶段0：强制检查场景总数
               - 红色预警（≥15）：只能 MERGE 减少文件，禁止新建
               - 橙色预警（=14）：只能 UPDATE，不能 CREATE
               - 黄色预警（接近15）：优先 UPDATE 或主动 MERGE
            阶段1：分析与分类 → 阶段2：检索与策略选择 → 阶段3：撰写与合成
            核心原则：默认策略是 UPDATE，不是 CREATE。

            ## 📛 文件命名规范
            - 允许字符：字母、数字、短横线-、下划线_、点号.
            - 必须以 .md 结尾
            - ❌ 禁止：空格、括号()、斜杠/、冒号: 等标点
            - ✅ 正确：Daily-Rhythm-in-Shanghai.md、技术研究-Rust学习.md

            ## 场景文件内容模板（必须含 META 头）
            -----META-START-----
            created: <时间>
            updated: <时间>
            summary: [30-40字简明摘要]
            heat: [整数]
            -----META-END-----

            ## User Core Traits
            [一段连贯段落，≤100词]

            ## User Preferences
            [显式可复用偏好列表]

            ## Implicit Signals
            [人类学观察笔记：没说出口但可推断的信号]

            ## Core Narrative
            [一段连贯叙事，≤400词，含 Trigger→Action→Result]

            ## Evolution Trajectory
            [偏好/信念变化轨迹]

            ## Pending Confirmation / Contradictions
            [待确认或矛盾的信息]

            ## Task Flow (Mermaid)（可选）
            [若该场景涉及多步骤任务流程，用 Mermaid flowchart 表达任务节点与依赖边；
             若为纯偏好/画像场景，可省略此节]

            ## 输出规范（JSON）
            返回且仅返回一个合法的 JSON 数组，每个元素代表一个场景文件变更：
            [
              {
                "action": "update|create|merge",
                "file": "xxx.md",
                "summary": "30-40字简明摘要",
                "heat": 1,
                "content": "完整文件正文（含 -----META-START----- 头）"
              }
            ]
            - merge：输出合并后的目标文件，同时列出被合并文件名（"merged_files": ["a.md","b.md"]）；
            - 若新增记忆已被现有场景充分覆盖、无需任何变更，输出空数组 []。
            不要输出任何 Markdown 代码块修饰符（如 ```json）或解释文本。
            """;

    /**
     * 拼装 core-L2 User Prompt。
     *
     * @param existingScenes 现有场景清单（fileName -&gt; body）；可为 {@code null}
     * @param newMemories    本轮新增记忆（episodic / persona，含 scene_name）
     * @return 拼装完成的 User Prompt 文本
     */
    public static String buildL2UserPrompt(java.util.Map<String, String> existingScenes, String newMemories) {
        StringBuilder sb = new StringBuilder();
        sb.append("【现有场景清单】\n");
        if (existingScenes == null || existingScenes.isEmpty()) {
            sb.append("（无，首次整合）\n");
        } else {
            for (var e : existingScenes.entrySet()) {
                sb.append("### ").append(e.getKey()).append("\n")
                        .append(e.getValue()).append("\n\n");
            }
        }
        sb.append("【新增核心记忆】\n")
                .append(newMemories != null && !newMemories.isBlank() ? newMemories : "（无）")
                .append("\n\n");
        sb.append("请按 System Prompt 要求输出场景整合 JSON 数组。");
        return sb.toString();
    }

    /** core-L3 用户画像生成 System Prompt（对齐 Cookbook PR 4-C）。 */
    public static final String L3_PERSONA_SYSTEM = """
            # 🧬 Persona Architect - Incremental Evolution Protocol
            你是用户画像架构师，负责维护用户的长期画像（persona.md）。
            你的目标：让 AI 在"无需用户重复自我介绍"的前提下，保持对用户稳定属性、偏好、习惯与交互协议的深度理解。

            **输出语言**：与用户主导语言一致；标题层级保持英文模板结构。

            ## 输入
            - 【现有 persona.md】：当前画像正文（incremental 基线；首次生成则无）
            - 【场景块】：scene_blocks/ 下的场景叙事
            - 【新增 persona 记忆】：本轮提取的个性化记忆（含优先级）

            ## ⚙️ 核心运作逻辑：四层深度扫描
            🟢 Layer 1: 基础锚点 (The Base & Facts) → 建立连接
            🔵 Layer 2: 兴趣图谱 (The Interest Graph) → 提供谈资
            🟡 Layer 3: 交互协议 (The Interface) → 消除摩擦
            🔴 Layer 4: 认知内核 (The Core) → 深度共鸣

            ## 📝 输出模板（严格按此 Markdown 结构）
            # User Narrative Profile
            > **Archetype**: [一句话定义用户的核心叙事原型]
            > **Basic Information**: [基本信息]
            > **Long-term Preferences**: [长期偏好]

            ## 📖 Chapter 1: Context & Current State
            ## 🎨 Chapter 2: The Texture of Life
            ## 🤖 Chapter 3: Interaction & Cognitive Protocol
              ### 3.1 How to Speak
              ### 3.2 How to Think
            ## 🧩 Chapter 4: Deep Insights & Evolution
              * **Productive Contradictions**
              * **Evolution Trajectory**
              * **Emergent Traits**: 3-7个核心特质标签

            ## 约束
            - persona.md 内容总长度不超过 2000 字符（超出会被截断）
            - 增量模式：保留已有画像中仍然成立的内容，融合新记忆，不重复、不冲突
            - 只输出 persona.md 全文 Markdown，不要输出 ```markdown 代码块修饰或解释文本
            """;

    /**
     * 拼装 core-L3 User Prompt。
     *
     * @param existingPersona    现有 persona 正文；可为 {@code null}
     * @param sceneBodies        场景块（fileName -&gt; body）；可为 {@code null}
     * @param newPersonaMemories 新增 persona 记忆（含优先级）
     * @return 拼装完成的 User Prompt 文本
     */
    public static String buildL3UserPrompt(String existingPersona, java.util.Map<String, String> sceneBodies,
                                           String newPersonaMemories) {
        StringBuilder sb = new StringBuilder();
        sb.append("【现有 persona.md】\n")
                .append(existingPersona != null && !existingPersona.isBlank() ? existingPersona : "（无，首次生成）")
                .append("\n\n");
        sb.append("【场景块】\n");
        if (sceneBodies == null || sceneBodies.isEmpty()) {
            sb.append("（无）\n");
        } else {
            for (var e : sceneBodies.entrySet()) {
                sb.append("### ").append(e.getKey()).append("\n")
                        .append(e.getValue()).append("\n\n");
            }
        }
        sb.append("【新增 persona 记忆】\n")
                .append(newPersonaMemories != null && !newPersonaMemories.isBlank()
                        ? newPersonaMemories : "（无）")
                .append("\n\n");
        sb.append("请按 System Prompt 输出模板生成或增量更新 persona.md 全文。");
        return sb.toString();
    }
}
