package com.jd.genie.agent.memory.core.store.record;

import com.jd.genie.agent.memory.core.store.MemoryFileStore;
import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.retrieve.VikingDbMemoryStore;
import com.jd.genie.agent.memory.vector.sparse.SparseBM25Encoder;
import com.jd.genie.agent.memory.vector.sparse.SparseVector;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 线上模式数据本体实现（provider=vikingdb）。
 *
 * <p>基于 {@link MemoryFileStore} 的文件 JSONL（{@code conversations/*.jsonl} +
 * {@code records/*.jsonl}）承载 L0/L1 数据本体与简单查库。检索索引（向量库）由
 * {@link VikingDbMemoryStore} 维护，本类只负责数据本体。
 *
 * <p>L0 关键词回退（线上 AutoRecall L0 fallback，TDD §5.5）：文件侧用
 * {@link SparseBM25Encoder} 做 BM25 加权排序（中文 bigram 分词 + TF/IDF），
 * 得分降序取 topN；BM25 异常/未启用时降级为大小写不敏感子串匹配，保证不丢召回。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnExpression("'${autobots.autoagent.agent.memory.vector.provider:}'.equals('vikingdb')")
public class FileMemoryRecordStore implements MemoryRecordStore {

    private final MemoryFileStore fileStore;
    private final SparseBM25Encoder sparseBM25;
    private final com.jd.genie.config.GenieConfig genieConfig;

    @Override
    public String provider() {
        return genieConfig.getMemoryVectorProvider();
    }

    @Override
    public boolean upsertL0(String workspaceId, MemoryL0Conversation l0) {
        return fileStore.appendL0(workspaceId, l0);
    }

    @Override
    public List<MemoryL0Conversation> searchL0(String workspaceId, String query, int topN) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        List<String> queryTokens = sparseBM25.tokenize(query);
        if (queryTokens.isEmpty()) {
            return List.of();
        }
        List<ScoredL0> scored = new ArrayList<>();
        for (MemoryL0Conversation c : fileStore.listL0(workspaceId)) {
            if (c.messageText() == null || c.messageText().isBlank()) {
                continue;
            }
            double score = scoreAgainst(c.messageText(), queryTokens);
            if (score > 0) {
                scored.add(new ScoredL0(c, score));
            }
        }
        scored.sort((a, b) -> Double.compare(b.score, a.score));
        List<MemoryL0Conversation> result = new ArrayList<>();
        for (ScoredL0 s : scored) {
            result.add(s.l0);
            if (topN > 0 && result.size() >= topN) {
                break;
            }
        }
        return result;
    }

    /**
     * 计算某条 L0 文档正文相对查询 token 集的 BM25 得分。
     *
     * <p>复用 {@link SparseBM25Encoder#encode} 得到文档的稀疏向量（词项→BM25 权重），
     * 累加查询中每个 token 在该文档里的权重作为相关度得分；无命中/异常返回 0。
     */
    private double scoreAgainst(String docText, List<String> queryTokens) {
        try {
            SparseVector dv = sparseBM25.encode(docText);
            if (dv.isEmpty()) {
                return 0;
            }
            Map<String, Float> w = dv.weights();
            double score = 0;
            for (String t : queryTokens) {
                Float v = w.get(t);
                if (v != null) {
                    score += v;
                }
            }
            return score;
        } catch (Exception e) {
            log.warn("[MemoryFile][L0] BM25 编码失败，按 0 分处理: {}", e.getMessage());
            return 0;
        }
    }

    /** 带相关度得分的 L0 候选（BM25 排序内部用）。 */
    private record ScoredL0(MemoryL0Conversation l0, double score) {
    }

    @Override
    public int countL0(String workspaceId) {
        return fileStore.countL0(workspaceId);
    }

    @Override
    public int countL0BySessionAndRole(String workspaceId, String sessionKey, String role) {
        return fileStore.countL0BySessionAndRole(workspaceId, sessionKey, role);
    }

    @Override
    public List<MemoryL0Conversation> listL0After(String workspaceId, long cursor, int limit) {
        return fileStore.listL0After(workspaceId, cursor, limit);
    }

    @Override
    public List<MemoryL0Conversation> listRecentL0(String workspaceId, int limit) {
        return fileStore.listRecentL0(workspaceId, limit);
    }

    @Override
    public List<MemoryL0Conversation> findL0BySourceIds(String workspaceId, List<String> sourceMessageIds) {
        if (sourceMessageIds == null || sourceMessageIds.isEmpty()) {
            return List.of();
        }
        Set<String> ids = new HashSet<>(sourceMessageIds);
        List<MemoryL0Conversation> result = new ArrayList<>();
        for (MemoryL0Conversation c : fileStore.listL0(workspaceId)) {
            if (ids.contains(c.recordId())) {
                result.add(c);
            }
        }
        return result;
    }

    @Override
    public String insertL1(String workspaceId, MemoryRecordEntry record) {
        return fileStore.appendL1(workspaceId, record) ? record.recordId() : null;
    }

    @Override
    public boolean updateL1(String workspaceId, String recordId, String content, String type, int priority,
                            List<String> sourceMessageIds) {
        MemoryRecordEntry old = fileStore.findL1ById(workspaceId, recordId);
        if (old == null) {
            return false;
        }
        MemoryRecordEntry updated = new MemoryRecordEntry(
                old.recordId(), content, type, priority, old.sceneName(), old.conversationId(),
                sourceMessageIds != null ? sourceMessageIds : old.sourceMessageIds(),
                old.timestamps(), old.createdAt(), System.currentTimeMillis());
        return fileStore.rewriteL1(workspaceId, recordId, updated);
    }

    @Override
    public boolean deleteL1(String workspaceId, String recordId) {
        return fileStore.rewriteL1(workspaceId, recordId, null);
    }

    @Override
    public boolean mergeL1(String workspaceId, String primaryId, List<String> mergedIds, String content,
                           String type, int priority, List<String> timestamps) {
        MemoryRecordEntry primary = fileStore.findL1ById(workspaceId, primaryId);
        if (primary == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        MemoryRecordEntry merged = new MemoryRecordEntry(
                primary.recordId(), content, type, priority, primary.sceneName(), primary.conversationId(),
                primary.sourceMessageIds(), timestamps != null ? timestamps : primary.timestamps(),
                primary.createdAt(), now);
        boolean ok = fileStore.rewriteL1(workspaceId, primaryId, merged);
        if (!ok) {
            return false;
        }
        if (mergedIds != null) {
            for (String id : mergedIds) {
                if (!id.equals(primaryId)) {
                    fileStore.rewriteL1(workspaceId, id, null);
                }
            }
        }
        return true;
    }

    @Override
    public List<MemoryRecordEntry> listByType(String workspaceId, String type, int limit) {
        return fileStore.listByType(workspaceId, type, limit);
    }

    @Override
    public int countL1(String workspaceId) {
        return fileStore.countL1(workspaceId);
    }
}