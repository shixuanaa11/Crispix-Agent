package com.jd.genie.agent.memory.core.recall;

import com.jd.genie.agent.memory.core.store.model.MemoryHit;
import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.record.MemoryRecordStore;
import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * AutoRecall 自动召回（对齐 v7 §7.6 / Cookbook §P4-E）。
 *
 * <p>{@code provider=sqlite} → keyword FTS（BM25）检索 {@code l1_records}；
 * {@code provider=pgvector} → dense + sparse + RRF 混合检索（同库 {@code l1_records}）；
 * {@code provider=vikingdb} → 向量库混合检索；命中不足时回退 L0 原始对话。
 *
 * <p>L0 回退（TDD §5.5）：统一走 {@link MemoryRecordStore#searchL0}
 * （sqlite：FTS5 trigram；pgvector：pg_trgm GIN + 短词 ILIKE；V1 文件侧关键词匹配）。
 *
 * <p>{@code recall.timeoutMs}（默认 5s）超时保护：任何异常/超时都跳过注入，不阻塞用户。
 *
 * <p>异步执行使用独立线程池 {@code RECALL_EXECUTOR}，避免依赖 ForkJoinPool.commonPool：
 * commonPool 会被应用内其他并行任务（L1/L2/L3 抽取、工具调用等）抢占，
 * 导致召回在极端负载下无法及时执行而超时丢召回。独立线程池保证召回时序稳定。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AutoRecall {

    /** 召回条数上限。 */
    private static final int MAX_ITEMS = 5;
    /** 召回块总字符预算。 */
    private static final int MAX_CHARS = 2000;
    /** 超时下限（毫秒）：即使配置缺失/异常也至少给足冷启动 SQLite 打开 + FTS 查询的时间，避免静默丢召回。 */
    private static final long MIN_TIMEOUT_MS = 1000;

    /** 专用召回线程池：单线程保序 + 防 commonPool 被抢占导致超时。 */
    private static final ExecutorService RECALL_EXECUTOR = Executors.newFixedThreadPool(2);

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(
                () -> { RECALL_EXECUTOR.shutdown(); }, "autorecall-executor-shutdown"));
    }

    private final MemoryVectorStore memoryVectorStore;
    private final MemoryRecordStore recordStore;
    private final GenieConfig genieConfig;

    /**
     * 执行自动召回并构建 {@code <relevant-memories>} 块正文（不含外层标签）。
     *
     * @param workspaceId 会话隔离键
     * @param userText    当前用户输入
     * @return 召回块正文；无命中/超时返回空串
     */
    public String recall(String workspaceId, String userText) {
        if (workspaceId == null || userText == null || userText.isBlank()) {
            return "";
        }
        long timeoutMs = Math.max(MIN_TIMEOUT_MS, genieConfig.getMemoryCoreRecallTimeoutMs());
        try {
            CompletableFuture<String> future = CompletableFuture.supplyAsync(
                    () -> doRecall(workspaceId, userText), RECALL_EXECUTOR);
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.warn("[MemoryCore][AutoRecall] 超时，跳过注入 workspaceId={} timeoutMs={}: {}",
                    workspaceId, timeoutMs, e.getMessage());
            return "";
        } catch (Exception e) {
            log.warn("[MemoryCore][AutoRecall] 召回失败，跳过注入 workspaceId={}: {}", workspaceId, e.getMessage());
            return "";
        }
    }

    private String doRecall(String workspaceId, String userText) {
        List<MemoryHit> l1 = memoryVectorStore.search(workspaceId, userText, MAX_ITEMS);
        StringBuilder sb = new StringBuilder();
        int charBudget = MAX_CHARS;
        int items = 0;
        for (MemoryHit hit : l1) {
            if (hit.content() == null || hit.content().isBlank()) {
                continue;
            }
            String line = "- [" + hit.type() + "] " + hit.content() + sourceSuffix(hit.sourceMessageIds()) + "\n";
            if (line.length() > charBudget || items >= MAX_ITEMS) {
                break;
            }
            sb.append(line);
            charBudget -= line.length();
            items++;
        }

        if (items < MAX_ITEMS) {
            items += appendL0Fallback(workspaceId, userText, sb, charBudget, items, MAX_ITEMS - items);
        }
        return sb.toString().trim();
    }

    /**
     * L1 命中不足时回退 L0（TDD §5.5）：统一走 {@link MemoryRecordStore#searchL0}，
     * 本地模式委托 SQLite 的 L0 关键词检索，线上模式走文件侧关键词匹配。
     *
     * @return 追加的条数
     */
    private int appendL0Fallback(String workspaceId, String userText, StringBuilder sb,
                                 int charBudget, int items, int budget) {
        List<MemoryL0Conversation> l0 = recordStore.searchL0(workspaceId, userText, budget);
        int added = 0;
        for (MemoryL0Conversation conv : l0) {
            if (conv.messageText() == null || conv.messageText().isBlank()) {
                continue;
            }
            String line = "- [conversation] " + truncate(conv.messageText(), 120) + "\n";
            if (line.length() > charBudget || items + added >= MAX_ITEMS) {
                break;
            }
            sb.append(line);
            charBudget -= line.length();
            added++;
        }
        return added;
    }

    private String truncate(String text, int maxLen) {
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }

    /**
     * 为召回记忆附带来源 message_id（S1 · 来源链接消费）。
     *
     * <p>让 LLM 知道每条记忆可下钻到原始对话；来源为空时返回空串（不附加）。
     *
     * @param sourceMessageIds 来源消息 ID 列表
     * @return {@code " (引源: msg_005, msg_008)"} 或空串
     */
    private String sourceSuffix(List<String> sourceMessageIds) {
        if (sourceMessageIds == null || sourceMessageIds.isEmpty()) {
            return "";
        }
        String joined = sourceMessageIds.stream().filter(s -> s != null && !s.isBlank())
                .limit(3)
                .collect(java.util.stream.Collectors.joining(", "));
        return joined.isEmpty() ? "" : " (引源: " + joined + ")";
    }
}
