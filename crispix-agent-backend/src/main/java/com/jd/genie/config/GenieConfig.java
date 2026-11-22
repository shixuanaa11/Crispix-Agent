package com.jd.genie.config;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.TypeReference;
import com.jd.genie.agent.embedding.EmbeddingSettings;
import com.jd.genie.agent.llm.LLMSettings;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@Getter
@Configuration
public class GenieConfig {

    private Map<String, String> plannerSystemPromptMap = new HashMap<>();
    @Value("${autobots.autoagent.planner.system_prompt:{}}")
    public void setPlannerSystemPromptMap(String list) {
        plannerSystemPromptMap = JSONObject.parseObject(list, new TypeReference<Map<String, String>>() {
        });
    }

    private Map<String, String> plannerNextStepPromptMap = new HashMap<>();
    @Value("${autobots.autoagent.planner.next_step_prompt:{}}")
    public void setPlannerNextStepPromptMap(String list) {
        plannerNextStepPromptMap = JSONObject.parseObject(list, new TypeReference<Map<String, String>>() {
        });
    }

    private Map<String, String> executorSystemPromptMap = new HashMap<>();
    @Value("${autobots.autoagent.executor.system_prompt:{}}")
    public void setExecutorSystemPromptMap(String list) {
        executorSystemPromptMap = JSONObject.parseObject(list, new TypeReference<Map<String, String>>() {
        });
    }

    private Map<String, String> executorNextStepPromptMap = new HashMap<>();
    @Value("${autobots.autoagent.executor.next_step_prompt:{}}")
    public void setExecutorNextStepPromptMap(String list) {
        executorNextStepPromptMap = JSONObject.parseObject(list, new TypeReference<Map<String, String>>() {
        });
    }

    private Map<String, String> executorSopPromptMap = new HashMap<>();
    @Value("${autobots.autoagent.executor.sop_prompt:{}}")
    public void setExecutorSopPromptMap(String list) {
        executorSopPromptMap = JSONObject.parseObject(list, new TypeReference<Map<String, String>>() {
        });
    }

    private Map<String, String> reactSystemPromptMap = new HashMap<>();
    @Value("${autobots.autoagent.react.system_prompt:{}}")
    public void setReactSystemPromptMap(String list) {
        reactSystemPromptMap = JSONObject.parseObject(list, new TypeReference<Map<String, String>>() {
        });
    }

    private Map<String, String> reactNextStepPromptMap = new HashMap<>();
    @Value("${autobots.autoagent.react.next_step_prompt:{}}")
    public void setReactNextStepPromptMap(String list) {
        reactNextStepPromptMap = JSONObject.parseObject(list, new TypeReference<Map<String, String>>() {
        });
    }

    @Value("${autobots.autoagent.planner.model_name:gpt-4o-0806}")
    private String plannerModelName;

    @Value("${autobots.autoagent.executor.model_name:gpt-4o-0806}")
    private String executorModelName;

    @Value("${autobots.autoagent.react.model_name:gpt-4o-0806}")
    private String reactModelName;

    @Value("${autobots.autoagent.tool.plan_tool.desc:}")
    private String planToolDesc;

    @Value("${autobots.autoagent.tool.code_agent.desc:}")
    private String codeAgentDesc;

    @Value("${autobots.autoagent.tool.file_tool.desc:}")
    private String fileToolDesc;

    @Value("${autoagent.image.tool.image_editing_tool.desc:}")
    private String ImageEditingToolDesc;

    // replicate Token
    @Value("${replicate.token}")
    private String REPLICATE_API_TOKEN;

    // prompt_opt_tool：阿里云百炼配置
    @Value("${autobots.autoagent.tool.prompt_opt_tool.dashscope-api-key:}")
    private String promptOptDashscopeApiKey;

    @Value("${autobots.autoagent.tool.prompt_opt_tool.app-id:}")
    private String promptOptAppId;

    /**
     * 图像编辑flux kontext 配置
     */
    private Map<String, Object> ImageEditToolParams = new HashMap<>();
    @Value("${autoagent.image.tool.image_editing_tool.params:{}}")
    public void setImageEditToolParams(String jsonStr) {
        this.ImageEditToolParams = JSON.parseObject(jsonStr, Map.class);
    }

    /**
     * planTool 配置
     */
    private Map<String, Object> planToolParams = new HashMap<>();
    @Value("${autobots.autoagent.tool.plan_tool.params:{}}")
    public void setPlanToolParams(String jsonStr) {
        this.planToolParams = JSON.parseObject(jsonStr, Map.class);
    }



    /**
     * fileTool 配置
     */
    private Map<String, Object> fileToolPamras = new HashMap<>();
    @Value("${autobots.autoagent.tool.file_tool.params:{}}")
    public void setFileoolPamras(String jsonStr) {
        this.fileToolPamras = JSON.parseObject(jsonStr, Map.class);
    }



    @Value("${autobots.autoagent.tool.file_tool.truncate_len:5000}")
    private Integer fileToolContentTruncateLen;



    @Value("${autobots.autoagent.planner.pre_prompt:分析问题并制定计划：}")
    private String planPrePrompt;

    @Value("${autobots.autoagent.task.pre_prompt:参考对话历史回答，}")
    private String taskPrePrompt;

    @Value("${autobots.autoagent.tool.clear_tool_message:1}")
    private String clearToolMessage;

    @Value("${autobots.autoagent.planner.close_update:1}")
    private String planningCloseUpdate;

    @Value("${autobots.autoagent.deep_search_page_count:5}")
    private String deepSearchPageCount;

    private Map<String, String> multiAgentToolListMap = new HashMap<>();
    @Value("${autobots.autoagent.tool_list:{}}")
    public void setMultiAgentToolList(String list) {
        multiAgentToolListMap = JSONObject.parseObject(list, new TypeReference<Map<String, String>>() {
        });
    }

    /**
     * LLM Settings
     */
    private Map<String, LLMSettings> llmSettingsMap;
    @Value("${llm.settings:{}}")
    public void setLLMSettingsMap(String jsonStr) {
        this.llmSettingsMap = JSON.parseObject(jsonStr, new TypeReference<Map<String, LLMSettings>>() {
        });
    }

    /**
     * Embedding Settings（OpenAI 兼容 /embeddings，对齐 llm.settings）
     */
    private Map<String, EmbeddingSettings> embeddingSettingsMap;

    @Value("${embedding.settings:{}}")
    public void setEmbeddingSettingsMap(String jsonStr) {
        this.embeddingSettingsMap = JSON.parseObject(jsonStr, new TypeReference<Map<String, EmbeddingSettings>>() {
        });
    }

    @Value("${autobots.autoagent.planner.max_steps:40}")
    private Integer plannerMaxSteps;

    @Value("${autobots.autoagent.executor.max_steps:40}")
    private Integer executorMaxSteps;

    @Value("${autobots.autoagent.react.max_steps:40}")
    private Integer reactMaxSteps;;

    @Value("${autobots.autoagent.executor.max_observe:10000}")
    private String maxObserve;

    @Value("${autobots.autoagent.code_interpreter_url:}")
    private String CodeInterpreterUrl;

    @Value("${autobots.autoagent.crispix_tool_url:http://127.0.0.1:8000}")
    private String crispixToolUrl;

    // 移除 DeepSearch URL 配置
    // @Value("${autobots.autoagent.deep_search_url:}")
    // private String DeepSearchUrl;

    // 注释 MCP 相关配置，保留作为扩展
    // @Value("${autobots.autoagent.mcp_client_url:}")
    // private String mcpClientUrl;

    // @Value("${autobots.autoagent.mcp_server_url:}")
    // private String[] mcpServerUrlArr;

    @Value("${autobots.autoagent.summary.system_prompt:}")
    private String summarySystemPrompt;

    /** 总结阶段专用模型，为空时沿用 planner/react 的 model_name */
    @Value("${autobots.autoagent.summary.model_name:}")
    private String summaryModelName;

    @Value("${autobots.autoagent.digital_employee_prompt:}")
    private String digitalEmployeePrompt;

    @Value("${autobots.autoagent.summary.message_size_limit:1000}")
    private Integer messageSizeLimit;

    /**
     * 注入模型上下文时，最多回放多少轮「已完成」的用户消息段（每段 user + assistant 各算半轮）
     */
    @Value("${autobots.autoagent.session_memory.max_turns:20}")
    private int sessionMemoryMaxTurns;

    /**
     * 每轮历史里 assistant 文本最大长度，超出截断，避免撑爆上下文
     */
    @Value("${autobots.autoagent.session_memory.max_assistant_chars_per_turn:16000}")
    private int sessionMemoryMaxAssistantCharsPerTurn;

    // ──────────────────── 运行时 observation masking（原 L4 子能力，保留） ────────────────────

    /** 对 message history 中冗长工具输出做选择性折叠 */
    @Value("${autobots.autoagent.agent.memory.observation_mask.enabled:true}")
    private boolean observationMaskEnabled;

    @Value("${autobots.autoagent.agent.memory.observation_mask.keep_recent_messages:6}")
    private int observationMaskKeepRecentMessages;

    @Value("${autobots.autoagent.agent.memory.observation_mask.max_obs_chars:2000}")
    private int observationMaskMaxObsChars;

    @Value("${autobots.autoagent.agent.memory.observation_mask.summary_chars:200}")
    private int observationMaskSummaryChars;

    private Map<String, String> sensitivePatterns = new HashMap<>();
    @Value("${autobots.autoagent.sensitive_patterns:{}}")
    public void setSensitivePatterns(String jsonStr) {
        this.sensitivePatterns = JSON.parseObject(jsonStr, new TypeReference<Map<String, String>>() {
        });
    }

    private Map<String, String> outputStylePrompts = new HashMap<>();
    @Value("${autobots.autoagent.output_style_prompts:{}}")
    public void setOutputStylePrompts(String jsonStr) {
        this.outputStylePrompts = JSON.parseObject(jsonStr, new TypeReference<Map<String, String>>() {
        });
    }

    private Map<String, String> messageInterval = new HashMap<>();
    @Value("${autobots.autoagent.message_interval:{}}")
    public void setMessageInterval(String jsonStr) {
        this.messageInterval = JSON.parseObject(jsonStr, new TypeReference<Map<String, String>>() {
        });
    }

    private String structParseToolSystemPrompt = "";
    @Value("${autobots.autoagent.struct_parse_tool_system_prompt:}")
    public void setStructParseToolSystemPrompt(String str) {
        this.structParseToolSystemPrompt = str;
    }

	@Value("${autobots.multiagent.sseClient.readTimeout:1800}")
	private Integer sseClientReadTimeout;

	@Value("${autobots.multiagent.sseClient.connectTimeout:1800}")
	private Integer sseClientConnectTimeout;

	@Value("${autobots.autoagent.genie_sop_prompt:}")
	private String genieSopPrompt;


    @Value("${autobots.autoagent.genie_base_prompt:}")
    private String genieBasePrompt;

    @Value("${autobots.autoagent.tool.task_complete_desc:当前task完成，请将当前task标记为 completed}")
    private String taskCompleteDesc;

    /**
     * 是否启用上下文压缩（默认启用）
     */
    @Value("${autobots.autoagent.context.compression_enabled:true}")
    private boolean contextCompressionEnabled;

    /**
     * 触发压缩的 token 占用阈值比例（默认 0.75，即使用量超过 maxInputTokens 的 75% 时压缩）
     */
    @Value("${autobots.autoagent.context.compression_threshold:0.75}")
    private double contextCompressionThreshold;

    /**
     * 压缩后保留的最近轮数（默认保留最近 5 轮对话）
     */
    @Value("${autobots.autoagent.context.keep_recent_rounds:5}")
    private int contextKeepRecentRounds;

    /**
     * 上下文压缩时使用的提示词，为空时使用默认提示词
     */
    @Value("${autobots.autoagent.context.compression_prompt:}")
    private String contextCompressionPrompt;

    // ──────────────────── Memory v5：结构化记忆（L1–L3 + 注入 + Pipeline） ────────────────────

    /** Memory v5 总开关：结构化记忆 L1–L3 + 短期 hydrate/checkpoint */
    @Value("${autobots.autoagent.agent.memory.enabled:false}")
    private boolean memoryEnabled;

    /** 短期记忆 checkpoint：写/读 conversation_checkpoint 表（hydrate 唯一真源；需先执行 DDL） */
    @Value("${autobots.autoagent.agent.memory.short_term.checkpoint_enabled:true}")
    private boolean shortTermCheckpointEnabled;

    /** checkpoint 单 conversation 最多持久化 message 条数（尾部保留） */
    @Value("${autobots.autoagent.agent.memory.short_term.max_messages:200}")
    private int shortTermCheckpointMaxMessages;

    /**
     * checkpoint miss 时是否允许回退产品表历史（{@code message_session}/{@code message_result}）。
     *
     * <p>命中回退路径时会自动将结果一次性回填进 {@code conversation_checkpoint}（见
     * {@code StandardHistoryHydrator}），使该 conversation 后续轮次直接命中 checkpoint、
     * 不再依赖此路径。待运维确认存量会话已完成回填（观察
     * {@code [Memory][Checkpoint] legacy_fallback} 日志不再出现）后，可将本项关闭以彻底下线
     * legacy 依赖；关闭后 checkpoint miss 将直接视为无历史，不再兜底。
     */
    @Value("${autobots.autoagent.agent.memory.short_term.legacy_fallback_enabled:true}")
    private boolean shortTermLegacyFallbackEnabled;

    /** 工具 offload：积压条数触发摘要 */
    @Value("${autobots.autoagent.agent.memory.offload.batch_size:4}")
    private int memoryOffloadBatchSize;

    /** 工具 offload：空闲毫秒触发摘要 */
    @Value("${autobots.autoagent.agent.memory.offload.idle_ms:600000}")
    private long memoryOffloadIdleMs;

    /** session_context 工具摘要注入上限 */
    @Value("${autobots.autoagent.agent.memory.injection.tool_summary_max_count:${autobots.autoagent.agent.memory.tool_summary.max_count:30}}")
    private int memoryToolSummaryMaxCount;

    /** 未指定任务模型时的默认模型；空则 fallback summary.model_name → react model */
    @Value("${autobots.autoagent.agent.memory.pipeline.llm.default_model:}")
    private String memoryPipelineLlmDefaultModel;

    @Value("${autobots.autoagent.agent.memory.pipeline.llm.l1_model:}")
    private String memoryPipelineLlmL1Model;

    @Value("${autobots.autoagent.agent.memory.pipeline.llm.l1_5_model:}")
    private String memoryPipelineLlmL15Model;

    @Value("${autobots.autoagent.agent.memory.pipeline.llm.l2_model:}")
    private String memoryPipelineLlmL2Model;

    @Value("${autobots.autoagent.agent.memory.pipeline.llm.l3_model:}")
    private String memoryPipelineLlmL3Model;

    @Value("${autobots.autoagent.agent.memory.pipeline.llm.offload_model:}")
    private String memoryPipelineLlmOffloadModel;

    /** 记忆 LLM 非流式调用温度 */
    @Value("${autobots.autoagent.agent.memory.pipeline.llm.temperature:0.01}")
    private double memoryPipelineLlmTemperature;

    /** 记忆 LLM 非流式调用超时（秒） */
    @Value("${autobots.autoagent.agent.memory.pipeline.llm.timeout_seconds:60}")
    private int memoryPipelineLlmTimeoutSeconds;

    // ──────────────────── v7 P1：offload 落盘（对齐腾讯 Agent Memory） ────────────────────

    /** offload agent 目录名：按 Agent 隔离，路径 {data_dir}/{agent_name}/ */
    @Value("${autobots.autoagent.agent.memory.offload.agent_name:default}")
    private String memoryOffloadAgentName;

    // ──────────────────── v7 P2：L1.5 门神 + L2 无限画布（对齐腾讯 Agent Memory） ────────────────────

    /** L1.5 判定失败后的重试延迟（毫秒，对齐 L15_RETRY_DELAY_MS=3000） */
    @Value("${autobots.autoagent.agent.memory.offload.l1_5_retry_delay_ms:3000}")
    private long memoryOffloadL15RetryDelayMs;

    /** L1.5 连续失败次数阈值：超过后 failSafe（pushBoundary short + activeMmd=null），不再反复触发 */
    @Value("${autobots.autoagent.agent.memory.offload.l1_5_null_threshold:3}")
    private int memoryOffloadL15NullThreshold;

    /** L2 触发：node_id=null 条目达到该阈值即触发画布维护（对齐 l2NullThreshold=4） */
    @Value("${autobots.autoagent.agent.memory.offload.l2_null_threshold:4}")
    private int memoryOffloadL2NullThreshold;

    /** L2 触发：距上次 L2 超过该秒数且存在新 null 条目即触发（对齐 l2TimeoutSeconds=300） */
    @Value("${autobots.autoagent.agent.memory.offload.l2_timeout_seconds:300}")
    private long memoryOffloadL2TimeoutSeconds;

    /** L2 wait 状态条目的重试阈值（秒，对齐 l2WaitRetrySeconds=120） */
    @Value("${autobots.autoagent.agent.memory.offload.l2_wait_retry_seconds:120}")
    private long memoryOffloadL2WaitRetrySeconds;

    /** L2 单次处理的最大工具条目数（对齐 L2_BATCH_SIZE=30） */
    @Value("${autobots.autoagent.agent.memory.offload.l2_batch_size:30}")
    private int memoryOffloadL2BatchSize;

    // ──────────────────── v7 P3：offload-L3 三级上下文压缩（对齐腾讯 Agent Memory） ────────────────────

    /** offload-L3 总开关：tencent_aligned=true 且本开关开时，BaseAgent 走 L3 压缩，skip 旧 ContextCompressionService */
    @Value("${autobots.autoagent.agent.memory.offload.l3_enabled:true}")
    private boolean memoryOffloadL3Enabled;

    /** L3 mild 触发阈值（窗口比例，对齐 mild 0.5） */
    @Value("${autobots.autoagent.agent.memory.offload.l3_mild_threshold:0.5}")
    private double memoryOffloadL3MildThreshold;

    /** L3 aggressive 触发阈值（窗口比例，对齐 aggressive 0.85） */
    @Value("${autobots.autoagent.agent.memory.offload.l3_aggressive_threshold:0.85}")
    private double memoryOffloadL3AggressiveThreshold;

    /** L3 emergency 触发阈值（窗口比例，对齐 emergency 0.95） */
    @Value("${autobots.autoagent.agent.memory.offload.l3_emergency_threshold:0.95}")
    private double memoryOffloadL3EmergencyThreshold;

    /** L3 emergency 压缩目标（窗口比例，对齐 emergencyTarget 0.6） */
    @Value("${autobots.autoagent.agent.memory.offload.l3_emergency_target:0.6}")
    private double memoryOffloadL3EmergencyTarget;

    /** L3 fast-path 快速跳过比例：估算值低于该比例直接跳过（对齐 0.4） */
    @Value("${autobots.autoagent.agent.memory.offload.l3_fast_skip_ratio:0.4}")
    private double memoryOffloadL3FastSkipRatio;

    /** L3 emergency 单条消息截断字符数（对齐 2000） */
    @Value("${autobots.autoagent.agent.memory.offload.l3_truncate_chars:2000}")
    private int memoryOffloadL3TruncateChars;

    /**
     * 是否启用 offload-L3 压缩（l3_enabled）。
     * 供 BaseAgent 判断是否走新压缩链路。
     */
    public boolean isMemoryOffloadL3Active() {
        return memoryOffloadL3Enabled;
    }

    // ──────────────────── v7 P4：长期记忆 core（SQLite FTS + 文件） ────────────────────

    /** core 总开关：启用 SQLite + persona.md/scene_blocks 链路 */
    @Value("${autobots.autoagent.agent.memory.core.enabled:true}")
    private boolean memoryCoreEnabled;

    /** AutoRecall 5s 超时保护（毫秒，对齐 recall.timeoutMs=5000） */
    @Value("${autobots.autoagent.agent.memory.core.recall_timeout_ms:5000}")
    private long memoryCoreRecallTimeoutMs;

    /** L1 触发：每满 N 条消息触发一次（对齐 everyNConversations=5） */
    @Value("${autobots.autoagent.agent.memory.core.every_n_conversations:5}")
    private int memoryCoreEveryNConversations;

    /** L1 失败重试间隔（毫秒，对齐 PR 4-D L1_RETRY_DELAY_MS=30s） */
    @Value("${autobots.autoagent.agent.memory.core.l1_retry_delay_ms:30000}")
    private long memoryCoreL1RetryDelayMs;

    /** L1 失败最大重试次数（对齐 PR 4-D L1_MAX_RETRIES=5） */
    @Value("${autobots.autoagent.agent.memory.core.l1_max_retries:5}")
    private int memoryCoreL1MaxRetries;

    /** L3 persona 触发：新记忆达到该阈值触发（对齐 persona.triggerEveryN=50） */
    @Value("${autobots.autoagent.agent.memory.core.persona_trigger_every_n:50}")
    private int memoryCorePersonaTriggerEveryN;

    /** idle flush：会话空闲超过该时长且有待处理 L0 消息时，定时器兜底触发一次 L1（毫秒） */
    @Value("${autobots.autoagent.agent.memory.core.idle_flush_ms:600000}")
    private long memoryCoreIdleFlushMs;

    /** idle 扫描周期（秒），PipelineManager 定时检查各活跃会话 */
    @Value("${autobots.autoagent.agent.memory.core.idle_scan_seconds:60}")
    private long memoryCoreIdleScanSeconds;

    /** L1 完成后延迟触发 L2 的间隔（毫秒，对齐 l2DelayAfterL1Ms=90s） */
    @Value("${autobots.autoagent.agent.memory.core.l2_delay_after_l1_ms:90000}")
    private long memoryCoreL2DelayAfterL1Ms;

    /** L2 最小触发间隔（毫秒，对齐 l2MinIntervalMs=900s，只降不升下限） */
    @Value("${autobots.autoagent.agent.memory.core.l2_min_interval_ms:900000}")
    private long memoryCoreL2MinIntervalMs;

    /** L2 最大触发间隔（毫秒，对齐 l2MaxIntervalMs=3600s，无新 L1 时保底触发） */
    @Value("${autobots.autoagent.agent.memory.core.l2_max_interval_ms:3600000}")
    private long memoryCoreL2MaxIntervalMs;

    /** 会话活跃窗口（毫秒，对齐 sessionActiveWindowMs=24h；冷会话豁免 max-interval L2） */
    @Value("${autobots.autoagent.agent.memory.core.session_active_window_ms:86400000}")
    private long memoryCoreSessionActiveWindowMs;

    /** 断点记忆（G7）：会话收尾时是否提取"断点总结"写入 L1 */
    @Value("${autobots.autoagent.agent.memory.core.interrupt_summary_enabled:true}")
    private boolean memoryCoreInterruptSummaryEnabled;

    /** 断点记忆（G7）：提取断点总结时读取的最近消息数上限 */
    @Value("${autobots.autoagent.agent.memory.core.interrupt_summary_batch:20}")
    private int memoryCoreInterruptSummaryBatch;

    /** 检索层后端：pgvector（★主方案，自托管单库免双写）| sqlite（本地 FTS，默认/降级）| vikingdb（线上向量库，P2） */
    @Value("${autobots.autoagent.agent.memory.vector.provider:sqlite}")
    private String memoryVectorProvider;

    /** 向量库 sparse 是否启用（TDD §5.3；线上混合检索用，本地 FTS 忽略） */
    @Value("${autobots.autoagent.agent.memory.vector.sparse.enabled:true}")
    private boolean memoryVectorSparseEnabled;

    /** 语义召回相似度准入下限（TDD 决策；线上向量库用，本地 FTS 忽略） */
    @Value("${autobots.autoagent.agent.memory.vector.min_similarity:0.35}")
    private double memoryVectorMinSimilarity;

    /** VikingDB 连接（火山裸向量库，P2） */
    @Value("${autobots.autoagent.agent.memory.vector.vikingdb.region:}")
    private String memoryVectorVikingdbRegion;

    @Value("${autobots.autoagent.agent.memory.vector.vikingdb.ak:}")
    private String memoryVectorVikingdbAk;

    @Value("${autobots.autoagent.agent.memory.vector.vikingdb.sk:}")
    private String memoryVectorVikingdbSk;

    @Value("${autobots.autoagent.agent.memory.vector.vikingdb.collection:crispix-memory}")
    private String memoryVectorVikingdbCollection;

    @Value("${autobots.autoagent.agent.memory.vector.vikingdb.endpoint:}")
    private String memoryVectorVikingdbEndpoint;

    /** embedding settings key + pgvector 维度 */
    @Value("${autobots.autoagent.agent.memory.vector.embedding.model:doubao-embedding}")
    private String memoryVectorEmbeddingModel;

    @Value("${autobots.autoagent.agent.memory.vector.embedding.dimension:1024}")
    private int memoryVectorEmbeddingDimension;

    /** sparse 后端：lucene | custom（中文分词策略） */
    @Value("${autobots.autoagent.agent.memory.vector.sparse.backend:custom}")
    private String memoryVectorSparseBackend;

    /** pgvector 连接（自托管单库免双写，provider=pgvector 时使用） */
    @Value("${autobots.autoagent.agent.memory.vector.pgvector.url:}")
    private String memoryVectorPgvectorUrl;

    @Value("${autobots.autoagent.agent.memory.vector.pgvector.username:}")
    private String memoryVectorPgvectorUsername;

    @Value("${autobots.autoagent.agent.memory.vector.pgvector.password:}")
    private String memoryVectorPgvectorPassword;

    /** l1_records 表名（预留，缺省固定表名） */
    @Value("${autobots.autoagent.agent.memory.vector.pgvector.table:l1_records}")
    private String memoryVectorPgvectorTable;

    /**
     * 是否启用长期记忆 core（core.enabled）。
     * 供 ContextInjector / MemoryPipeline 判断注入数据源是否切换到文件 + SQLite。
     */
    public boolean isMemoryCoreActive() {
        return memoryCoreEnabled;
    }

    public boolean isMemoryCoreEnabled() {
        return memoryCoreEnabled;
    }

    public boolean isMemoryCoreInterruptSummaryEnabled() {
        return memoryCoreInterruptSummaryEnabled;
    }

    public int getMemoryCoreInterruptSummaryBatch() {
        return memoryCoreInterruptSummaryBatch;
    }

    public String getMemoryVectorProvider() {
        return memoryVectorProvider;
    }

    public boolean isMemoryVectorSparseEnabled() {
        return memoryVectorSparseEnabled;
    }

    public double getMemoryVectorMinSimilarity() {
        return memoryVectorMinSimilarity;
    }

    public String getMemoryVectorVikingdbRegion() {
        return memoryVectorVikingdbRegion;
    }

    public String getMemoryVectorVikingdbAk() {
        return memoryVectorVikingdbAk;
    }

    public String getMemoryVectorVikingdbSk() {
        return memoryVectorVikingdbSk;
    }

    public String getMemoryVectorVikingdbCollection() {
        return memoryVectorVikingdbCollection;
    }

    public String getMemoryVectorVikingdbEndpoint() {
        return memoryVectorVikingdbEndpoint;
    }

    public String getMemoryVectorEmbeddingModel() {
        return memoryVectorEmbeddingModel;
    }

    public int getMemoryVectorEmbeddingDimension() {
        return memoryVectorEmbeddingDimension;
    }

    public String getMemoryVectorSparseBackend() {
        return memoryVectorSparseBackend;
    }

    public String getMemoryVectorPgvectorUrl() {
        return memoryVectorPgvectorUrl;
    }

    public String getMemoryVectorPgvectorUsername() {
        return memoryVectorPgvectorUsername;
    }

    public String getMemoryVectorPgvectorPassword() {
        return memoryVectorPgvectorPassword;
    }

    public String getMemoryVectorPgvectorTable() {
        return memoryVectorPgvectorTable;
    }

    /**
     * 是否启用 conversation_checkpoint 短期记忆（需 memory.enabled 且 DDL 已执行）。
     */
    public boolean isShortTermCheckpointEnabled() {
        return memoryEnabled && shortTermCheckpointEnabled;
    }

    /**
     * 是否允许 checkpoint miss 时回退产品表历史（legacy fallback，见 {@link #shortTermLegacyFallbackEnabled}）。
     */
    public boolean isShortTermLegacyFallbackEnabled() {
        return isShortTermCheckpointEnabled() && shortTermLegacyFallbackEnabled;
    }

}
