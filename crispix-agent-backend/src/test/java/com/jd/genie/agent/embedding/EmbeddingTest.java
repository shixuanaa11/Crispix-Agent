package com.jd.genie.agent.embedding;

import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.config.GenieConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Embedding 单元测试：空参防御 + 维度配置（Mock Spring 上下文）。
 */
class EmbeddingTest {

    private ApplicationContext appCtx;
    private GenieConfig genieConfig;

    @BeforeEach
    void setUp() {
        appCtx = mock(ApplicationContext.class);
        genieConfig = new GenieConfig();
        ReflectionTestUtils.setField(genieConfig, "memoryVectorEmbeddingModel", "doubao-embedding");
        ReflectionTestUtils.setField(genieConfig, "memoryVectorEmbeddingDimension", 1024);

        Map<String, EmbeddingSettings> settings = new HashMap<>();
        settings.put("doubao-embedding", EmbeddingSettings.builder()
                .model("doubao-embedding")
                .apiKey("")
                .baseUrl("https://ark.cn-beijing.volces.com/api/v3")
                .interfaceUrl("/embeddings")
                .dimension(1024)
                .timeoutSeconds(30)
                .build());
        ReflectionTestUtils.setField(genieConfig, "embeddingSettingsMap", settings);

        when(appCtx.getBean(GenieConfig.class)).thenReturn(genieConfig);
        SpringContextHolder holder = new SpringContextHolder();
        holder.setApplicationContext(appCtx);
    }

    @AfterEach
    void tearDown() {
        SpringContextHolder holder = new SpringContextHolder();
        holder.setApplicationContext(null);
    }

    @Test
    void embed_blankText_returnsEmptyArray() {
        Embedding embedding = new Embedding("doubao-embedding");
        assertTrue(embedding.embed("").length == 0);
        assertTrue(embedding.embed(null).length == 0);
        assertTrue(embedding.embed("   ").length == 0);
    }

    @Test
    void embed_withoutApiKey_returnsEmptyArray() {
        Embedding embedding = new Embedding("doubao-embedding");
        assertTrue(embedding.embed("用户偏好暖色手机壳").length == 0);
    }

    @Test
    void embedBatch_matchesInputLength() {
        Embedding embedding = new Embedding("doubao-embedding");
        float[][] result = embedding.embedBatch(new String[]{"a", "b", "c"});
        assertEquals(3, result.length);
        for (float[] v : result) {
            assertTrue(v.length == 0);
        }
    }

    @Test
    void dimension_readsSettings() {
        Embedding embedding = new Embedding("doubao-embedding");
        assertEquals(1024, embedding.dimension());
    }
}
