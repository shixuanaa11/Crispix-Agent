package com.jd.genie.agent.memory.vector.sparse;

import com.jd.genie.config.GenieConfig;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2 SparseBM25Encoder 单元测试：中文分词 + BM25 权重。
 */
class SparseBM25EncoderTest {

    private final SparseBM25Encoder encoder = new SparseBM25Encoder(new GenieConfig());

    @Test
    void emptyText_returnsEmptyVector() {
        assertTrue(encoder.encode("").isEmpty());
        assertTrue(encoder.encode(null).isEmpty());
        assertTrue(encoder.encode("   ").isEmpty());
    }

    @Test
    void tokenize_chineseBigram_englishToken() {
        // 中文按 bigram，英文/数字按连续 token
        List<String> tokens = encoder.tokenize("手机壳 暖色 i7 16G");
        assertTrue(tokens.stream().anyMatch(t -> t.equalsIgnoreCase("i7")), "应含英文 token i7: " + tokens);
        assertTrue(tokens.stream().anyMatch(t -> t.equalsIgnoreCase("16g")), "应含英文 token 16g: " + tokens);
        // 中文 bigram：手机 -> 机壳 等两个字符的组合应出现
        assertTrue(tokens.contains("手机") || tokens.contains("机壳"), "应含中文 bigram: " + tokens);
    }

    @Test
    void encode_producesNonEmptyWeights_withChinese() {
        SparseVector v = encoder.encode("用户偏好暖色简约风的手机壳");
        assertFalse(v.isEmpty());
        assertFalse(v.weights().isEmpty());
        // 权重应为正
        for (Float w : v.weights().values()) {
            assertTrue(w > 0, "权重应为正: " + w);
        }
    }

    @Test
    void encode_englishTokens_weightsPresent() {
        SparseVector v = encoder.encode("笔记本需要 i7 处理器 16G 内存");
        Map<String, Float> w = v.weights();
        assertFalse(w.isEmpty());
    }

    @Test
    void registerDocument_idf_prefersRareTerms() {
        // 同一语料下：低频专有词（外星人）的 IDF 权重应高于高频词（手机壳）
        for (int i = 0; i < 50; i++) {
            encoder.registerDocument("手机壳 手机壳 手机壳 通用词");
        }
        encoder.registerDocument("外星人 特别名词");
        SparseVector v = encoder.encode("手机壳 外星人");
        Float common = v.weights().get("手机");
        Float rare = v.weights().get("外星");
        assertTrue(common != null && rare != null, "两个词都应出现在权重中: " + v.weights());
        assertTrue(rare > common, "低频词权重应更高: common=" + common + " rare=" + rare);
    }
}