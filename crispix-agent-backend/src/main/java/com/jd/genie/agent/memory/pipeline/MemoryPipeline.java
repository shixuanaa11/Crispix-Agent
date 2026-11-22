package com.jd.genie.agent.memory.pipeline;

import com.jd.genie.agent.agent.BaseAgent;
import com.jd.genie.agent.memory.core.CoreMemoryPipeline;
import com.jd.genie.agent.memory.history.HistoryHydrator;
import com.jd.genie.agent.memory.history.NoOpHistoryHydrator;
import com.jd.genie.agent.memory.history.LegacySessionHydrator;
import com.jd.genie.agent.memory.history.StandardHistoryHydrator;
import com.jd.genie.agent.memory.history.checkpoint.ConversationCheckpointService;
import com.jd.genie.agent.memory.injection.ContextInjector;
import com.jd.genie.agent.memory.offload.CanvasBuilder;
import com.jd.genie.agent.memory.offload.MmdInjector;
import com.jd.genie.agent.memory.offload.OffloadManager;
import com.jd.genie.agent.memory.offload.TaskBoundaryJudge;
import com.jd.genie.agent.memory.read.NoOpPromptReader;
import com.jd.genie.agent.memory.read.PromptReader;
import com.jd.genie.agent.memory.read.PromptReaderImpl;
import com.jd.genie.agent.memory.write.MemoryWriter;
import com.jd.genie.agent.memory.write.MemoryWriterImpl;
import com.jd.genie.agent.memory.write.NoOpMemoryWriter;
import com.jd.genie.config.GenieConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

/**
 * 记忆模块唯一对外门面（per-session）。
 *
 * <p>读写分离：Agent / Handler 仅依赖本门面，通过细粒度访问子方法获取各层能力。
 * 作为 prototype 实例，每个会话由 {@link MemoryPipelineFactory} 打开并初始化。
 *
 * <p><b>记忆分层（L4 已退役，当前架构）</b>
 * <ul>
 *   <li><b>短期 / OpenClaw 层</b>：{@link #history()} → 优先 {@code conversation_checkpoint}
 *       （对齐 LangGraph checkpointer）；miss 时回退产品表历史（legacy_fallback，见
 *       {@code StandardHistoryHydrator}），命中后自动回填 checkpoint 完成迁移，
 *       可通过 {@code short_term.legacy_fallback_enabled=false} 整体关闭</li>
 *   <li><b>结构化注入 L1–L3</b>：{@link #prompt()} → persona / scene / recalled / session_context</li>
 *   <li><b>会话 Offload</b>：{@link #writer()} + {@link #taskBoundary()} / {@link #canvas()} / {@link #mmdInjector()}
 *       → jsonl + MMD + L1.5/L2/L3 压缩</li>
 *   <li><b>长期 Core</b>：{@link #core()} → SQLite FTS + persona/scene 文件</li>
 *   <li><b>产品历史</b>：{@code message_session} + {@code message} + {@code message_result}
 *       （前端展示为主，与 checkpoint 分表存储；同时被 legacy_fallback 复用为兜底数据源）</li>
 * </ul>
 *
 * <p><b>典型调用时序（React / Plan Handler）</b>
 * <ol>
 *   <li>{@code factory.open(appId, appId, sessionId)} → {@link #init(String, String, String)}</li>
 *   <li>回合开始：{@link #history()}.{@link HistoryHydrator#hydrate hydrate}(agent, ctx)</li>
 *   <li>每步 think：{@link #prompt()}.build(ctx) 注入 L1–L3</li>
 *   <li>工具执行：{@link #writer()}.captureToolResult / captureArtifact</li>
 *   <li>回合结束：{@link #writer()}.finishTurn（含 checkpoint 写 + core-L0 双写）</li>
 *   <li>{@link #close()} 清理会话级状态</li>
 * </ol>
 *
 * @author axuan
 * @since 1.0.0
 * @see MemoryPipelineFactory
 */
@Slf4j
@Component
@Scope("prototype")
public class MemoryPipeline {

    @Autowired
    private ApplicationContext applicationContext;
    /** L1–L3 注入块组装（persona / scene / recalled / session_context） */
    @Autowired
    private ContextInjector contextInjector;
    /** 解析当前轮次序号（1-based） */
    @Autowired
    private TurnIndexResolver turnIndexResolver;
    @Autowired
    private GenieConfig genieConfig;
    /** L1.5 任务边界判定（每轮 run 开始） */
    @Autowired
    private TaskBoundaryJudge taskBoundaryJudge;
    /** offload-L2 无限画布维护 */
    @Autowired
    private CanvasBuilder canvasBuilder;
    /** 活跃画布 MMD 注入（current_task_context） */
    @Autowired
    private MmdInjector mmdInjector;
    /** 长期记忆 core 管线（SQLite FTS + persona/scene） */
    @Autowired
    private CoreMemoryPipeline coreMemoryPipeline;

    /** 沙箱 / events 隔离键（通常 = appId） */
    private String sandboxSessionId;
    /** 对话 ID（= appId / conversationId） */
    private String conversationId;
    /** 本轮 message_session.session_id（产品 UI / turn 计数，不参与 hydrate） */
    private String currentSessionId;

    /** L1–L3 读路径；memory.enabled=false 时为 NoOp */
    private PromptReader promptReader;
    /** 短期记忆读路径；memory.enabled=false 时为 NoOp */
    private HistoryHydrator historyHydrator;
    /** 统一写路径；memory.enabled=false 时为 NoOp */
    private MemoryWriter writer;

    /**
     * 初始化门面，按 {@code memory.enabled} 装配读写链路。
     *
     * <p>memory.enabled=true 时：
     * <ul>
     *   <li>hydrate：{@link StandardHistoryHydrator}（checkpoint 优先，miss 时 legacy_fallback）</li>
     *   <li>prompt：{@link PromptReaderImpl}</li>
     *   <li>writer：{@link MemoryWriterImpl}（offload + core + checkpoint 写）</li>
     * </ul>
     *
     * @param conversationId   对话 ID（= appId），不能为 null
     * @param sandboxSessionId 沙箱 / events 隔离键（= appId），不能为 null
     * @param currentSessionId 本轮 MessageSession ID（产品 UI 用），不能为 null
     */
    public void init(String conversationId, String sandboxSessionId, String currentSessionId) {
        this.conversationId = conversationId;
        this.sandboxSessionId = sandboxSessionId;
        this.currentSessionId = currentSessionId;

        if (genieConfig.isMemoryEnabled()) {
            ConversationCheckpointService checkpointService =
                    applicationContext.getBean(ConversationCheckpointService.class);
            LegacySessionHydrator legacySessionHydrator =
                    applicationContext.getBean(LegacySessionHydrator.class);
            this.historyHydrator = new StandardHistoryHydrator(
                    checkpointService,
                    legacySessionHydrator,
                    genieConfig,
                    conversationId,
                    currentSessionId);
            OffloadManager offloadManager = applicationContext.getBean(OffloadManager.class);
            offloadManager.init(sandboxSessionId, conversationId);

            this.promptReader = new PromptReaderImpl(contextInjector);
            this.writer = new MemoryWriterImpl(
                    offloadManager,
                    sandboxSessionId,
                    currentSessionId,
                    conversationId,
                    true,
                    coreMemoryPipeline,
                    checkpointService,
                    genieConfig);

            log.info("[Memory][MemoryPipeline] 已打开 memory.enabled sandboxSessionId={} conversationId={} "
                            + "checkpoint={}",
                    sandboxSessionId, conversationId, genieConfig.isShortTermCheckpointEnabled());
        } else {
            this.historyHydrator = new NoOpHistoryHydrator();
            this.promptReader = new NoOpPromptReader();
            this.writer = new NoOpMemoryWriter();
            log.info("[Memory][MemoryPipeline] 已打开 no-op conversationId={}", conversationId);
        }
    }

    /**
     * L1–L3 系统提示词 / next_step 注入（每轮 think 前调用）。
     *
     * @return 提示词读取器；memory.enabled=false 时返回 no-op 实现
     */
    public PromptReader prompt() {
        return promptReader;
    }

    /**
     * 短期记忆 hydrate（OpenClaw / checkpointer 层）。
     *
     * <p>每轮回合开始调用一次：仅读 {@code conversation_checkpoint}。
     * MySQL 产品历史表仅服务前端展示，不在此路径使用。
     *
     * @return 历史水合器；memory.enabled=false 时返回 no-op 实现
     */
    public HistoryHydrator history() {
        return historyHydrator;
    }

    /**
     * 统一写路径（工具 capture + 回合收尾 + checkpoint 持久化）。
     *
     * @return 记忆写器；memory.enabled=false 时返回 no-op 实现
     */
    public MemoryWriter writer() {
        return writer;
    }

    /**
     * L1.5 任务生命周期门禁（每轮 {@code run(query)} 开始判定）。
     *
     * @return 任务边界判定器
     */
    public TaskBoundaryJudge taskBoundary() {
        return taskBoundaryJudge;
    }

    /**
     * offload-L2 无限画布维护（L2 触发点）。
     *
     * @return 画布构建器
     */
    public CanvasBuilder canvas() {
        return canvasBuilder;
    }

    /**
     * 活跃画布注入（{@code current_task_context} / MMD）。
     *
     * @return MMD 注入器
     */
    public MmdInjector mmdInjector() {
        return mmdInjector;
    }

    /**
     * 长期记忆 core 管线（SQLite FTS + persona/scene 文件）。
     *
     * @return core 记忆管线
     */
    public CoreMemoryPipeline core() {
        return coreMemoryPipeline;
    }

    /**
     * 解析当前轮次序号（1-based）。
     *
     * @param agent 当前 Agent，不能为 null
     * @return 当前轮次序号，从 1 开始
     */
    public int resolveTurnIndex(BaseAgent agent) {
        String userId = agent.getContext() != null ? agent.getContext().getUserId() : null;
        return turnIndexResolver.resolve(conversationId, userId, agent.getMemory());
    }

    /**
     * 会话结束：清理会话级状态（prototype 实例随请求结束丢弃，此处主要打日志）。
     */
    public void close() {
        log.info("[Memory][MemoryPipeline] 已关闭 sandboxSessionId={} conversationId={}",
                sandboxSessionId, conversationId);
    }
}
