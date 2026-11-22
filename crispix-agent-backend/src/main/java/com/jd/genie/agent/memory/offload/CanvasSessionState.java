package com.jd.genie.agent.memory.offload;

import com.jd.genie.agent.memory.dto.TaskJudgment;
import lombok.Data;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Per-session 无限画布（offload-L2）状态（对齐后端 {@code OffloadStateManager} 核心字段）。
 *
 * <p>实例由 {@link SessionRegistry} 按 sessionId 管理，随会话结束清理。
 * 非持久化：重启后从 {@code state.json} / mmd 文件重建。
 *
 * @author axuan
 * @since 1.0.0
 */
@Data
public class CanvasSessionState {

    /**
     * 会话隔离键（= conversationId）
     */
    private final String sessionId;

    /**
     * 当前活跃 mmd 文件名（{@code NNN-label.mmd}），null 表示无活跃画布（闲聊/短任务）
     */
    private volatile String activeMmdFile;

    /**
     * 当前活跃 mmd 的 label（文件名中去掉序号后缀）
     */
    private volatile String activeMmdLabel;

    /**
     * mmd 序号计数器（对齐 mmdCounter）
     */
    private volatile int mmdCounter;

    /**
     * L1.5 是否已判定完成（l15Settled），L2 触发必须等待它为 true
     */
    private volatile boolean l15Settled;

    /**
     * 上一次 L2 触发时间（ISO），用于超时触发判断
     */
    private volatile String lastL2TriggerTime;

    /**
     * 上次 L1.5 prompt hash，同轮去重（同 session 同 prompt 只判定一次）
     */
    private volatile String lastL15PromptHash;

    /**
     * L1.5 连续返回 null 的次数，超过阈值触发 failSafe
     */
    private volatile int l15ConsecutiveNullCount;

    /**
     * 已处理的 toolCallId 集合（去重，避免重复触发 L1/L2）
     */
    private final Set<String> processedToolCallIds = ConcurrentHashMap.newKeySet();

    /**
     * 历史 mmd 文件 → taskGoal 元数据（availableMmds 用，最多保留 10 个）
     */
    private final Map<String, String> mmdMetaMap = new ConcurrentHashMap<>();

    /**
     * L2 单飞锁：同一 session 同时只允许一个 L2 生成任务
     */
    private final AtomicBoolean l2Running = new AtomicBoolean(false);

    /**
     * 已注入 mmd 的指纹（供增量更新判断是否变化）
     */
    private volatile String injectedMmdFingerprint;

    /**
     * 已判定 L1.5 的轮次（-1 = 未判定）：同一用户轮次内只判定一次，PlanSolve 内部 planning/executor 复用
     */
    private volatile int lastJudgedTurnIndex = -1;

    /**
     * 最近一次 L1.5 判定结果（内存态，不持久化）。
     *
     * PlanSolve Checkpoint-Resume 恢复判定使用：用户新会话"继续执行"时，
     * 通过 isContinuation 区分"延续旧任务"与"开启新任务"（新任务场景
     * 必须跳过 checkpoint 恢复，并清理废弃的旧 checkpoint）。
     */
    private volatile TaskJudgment lastJudgment;

    /**
     * L1.5 判定时的 offload 条目边界（对齐后端 pushBoundary(entryCounter)）。
     *
     * 任务切换后，边界之前的 null 条目属于旧任务，不归入新画布（task_switch_flush）。
     * -1 表示未设定（无历史条目）。
     */
    private volatile int l15BoundaryEntryCount = -1;

    /**
     * 以会话隔离键创建画布状态。
     *
     * @param sessionId 会话隔离键（= conversationId），不能为 null
     */
    public CanvasSessionState(String sessionId) {
        this.sessionId = sessionId;
    }
}