package com.jd.genie.agent.memory.vector.sparse;

import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 独立 Sparse-BM25 编码器（对齐腾讯 sparse encoder，不依赖 SQLite FTS）。
 *
 * <p>把文本编码为「词项 -> BM25 权重」的稀疏向量，供向量库混合检索的关键词路使用。
 * 词项由中文分词产生：中文按 Bigram（2-gram）+ 白话切分，英文/数字按 token 切分，
 * 保证查询侧与文档侧使用同一分词器，稀疏维度对齐。
 *
 * <p>权重计算：term frequency（TF）+ 文档长度归一化 + 近似 IDF（全局 df 由
 * {@link #registerDocument} 增量统计，未注册时用默认 IDF）。空文本返回空向量。
 *
 * <p>TDD §5.5 决策：中文场景必须分词，否则 BM25 关键词召回与专有名词命中目标落空。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SparseBM25Encoder {

    private static final Pattern CJK = Pattern.compile("[\u4e00-\u9fa5]");
    private static final Pattern WORD = Pattern.compile("[a-zA-Z0-9]+|[\\u4e00-\\u9fa5]");

    /** BM25 参数。 */
    private static final double K1 = 1.2;
    private static final double B = 0.75;
    private static final double DEFAULT_IDF = 1.0;

    private final GenieConfig genieConfig;

    /** 全局词频统计（df：出现该词的文档数），用于 IDF。 */
    private final Map<String, Integer> globalDf = new HashMap<>();
    private long globalDocCount;

    /**
     * 中文分词：返回词的稠密 token 列表（包含 bigram 展开）。
     *
     * <p>实现：抽取所有中文字符走 bigram，英文/数字按连续 token 保留。
     * 专有名词（如 i7、v3、手机壳）通过 bigram 保留子串可被关键词命中。
     *
     * @param text 待分词文本
     * @return token 列表（词，可重复）
     */
    public List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return tokens;
        }
        // 英文/数字连续段
        Matcher wordMatcher = Pattern.compile("[a-zA-Z0-9]+").matcher(text);
        // 中文连续段 → bigram
        StringBuilder cjkRun = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (CJK.matcher(String.valueOf(c)).matches()) {
                cjkRun.append(c);
            } else {
                if (cjkRun.length() > 0) {
                    tokens.addAll(bigram(cjkRun.toString()));
                    cjkRun.setLength(0);
                }
                // 非中文、非字母数字：跳过标点空白
            }
        }
        if (cjkRun.length() > 0) {
            tokens.addAll(bigram(cjkRun.toString()));
        }
        // 英文/数字 token（与中文 bigram 混合，供专有名词召回）
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            tokens.add(m.group().toLowerCase());
        }
        return tokens;
    }

    private List<String> bigram(String cjk) {
        List<String> grams = new ArrayList<>();
        if (cjk.length() == 1) {
            grams.add(cjk);
            return grams;
        }
        for (int i = 0; i < cjk.length() - 1; i++) {
            grams.add(cjk.substring(i, i + 2));
        }
        // 保留整体，提升专有名词完整命中
        if (cjk.length() <= 6) {
            grams.add(cjk);
        }
        return grams;
    }

    /**
     * 对单条文本编码为稀疏向量。
     *
     * @param text 待编码文本
     * @return 稀疏向量（词 -> 权重）；空文本返回空向量
     */
    public SparseVector encode(String text) {
        List<String> tokens = tokenize(text);
        if (tokens.isEmpty()) {
            return SparseVector.empty();
        }
        Map<String, Integer> tf = new HashMap<>();
        for (String t : tokens) {
            tf.merge(t, 1, Integer::sum);
        }
        Map<String, Float> weights = new LinkedHashMap<>();
        int docLen = tokens.size();
        double avgDl = Math.max(1, globalDocCount == 0 ? docLen : (double) estimateAvgDocLen(docLen));
        for (Map.Entry<String, Integer> e : tf.entrySet()) {
            String term = e.getKey();
            double df = globalDf.getOrDefault(term, 1);
            double idf = Math.log((globalDocCount + 1) / (df + 0.5) + 1);
            double tfNorm = e.getValue().doubleValue() * (K1 + 1)
                    / (e.getValue() + K1 * (1 - B + B * (docLen / avgDl)));
            weights.put(term, (float) (idf * tfNorm));
        }
        return new SparseVector(weights);
    }

    private double estimateAvgDocLen(int currentDocLen) {
        // 无全局统计时的近似：用当前文档长度作为平均长度估计
        return currentDocLen;
    }

    /**
     * 注册一篇已入库文档（供 IDF 统计）。调用方在写入向量库时调用，
     * 使 BM25 的 IDF 随语料增长而更准确。
     *
     * @param text 文档文本
     */
    public void registerDocument(String text) {
        List<String> tokens = tokenize(text);
        if (tokens.isEmpty()) {
            return;
        }
        synchronized (globalDf) {
            for (String t : new java.util.HashSet<>(tokens)) {
                globalDf.merge(t, 1, Integer::sum);
            }
            globalDocCount++;
        }
    }

    /** 是否启用 sparse（读配置）。 */
    public boolean enabled() {
        return genieConfig.isMemoryVectorSparseEnabled();
    }
}