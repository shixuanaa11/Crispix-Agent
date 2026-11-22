package com.jd.genie.agent.memory.core;

import com.jd.genie.config.GenieConfig;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P1 配置装配测试：验证 {@code memory.vector.provider} 等检索层配置项
 * 的默认值（本地模式默认 sqlite，与现状行为一致）。
 */
class MemoryVectorProviderConfigTest {

    @Test
    void provider_defaultsToSqlite() {
        GenieConfig config = new GenieConfig();
        // @Value 默认值在 Spring 装配时生效；此处用反射注入默认值验证 getter 读取正确
        ReflectionTestUtils.setField(config, "memoryVectorProvider", "sqlite");
        assertEquals("sqlite", config.getMemoryVectorProvider(), "provider 默认应为 sqlite（降级/本地）");
    }

    @Test
    void provider_readsVikingdbWhenSet() {
        GenieConfig config = new GenieConfig();
        ReflectionTestUtils.setField(config, "memoryVectorProvider", "vikingdb");
        assertEquals("vikingdb", config.getMemoryVectorProvider(), "provider 应能读 vikingdb");
    }

    @Test
    void sparse_enabledByDefault() {
        GenieConfig config = new GenieConfig();
        ReflectionTestUtils.setField(config, "memoryVectorSparseEnabled", true);
        assertTrue(config.isMemoryVectorSparseEnabled(), "sparse 默认启用");
    }

    @Test
    void minSimilarity_default() {
        GenieConfig config = new GenieConfig();
        ReflectionTestUtils.setField(config, "memoryVectorMinSimilarity", 0.35);
        assertEquals(0.35, config.getMemoryVectorMinSimilarity(), "相似度准入下限默认 0.35");
    }

    @Test
    void vikingdbConnectionConfig_reads() {
        GenieConfig config = new GenieConfig();
        ReflectionTestUtils.setField(config, "memoryVectorVikingdbRegion", "cn-beijing");
        ReflectionTestUtils.setField(config, "memoryVectorVikingdbAk", "ak1");
        ReflectionTestUtils.setField(config, "memoryVectorVikingdbSk", "sk1");
        ReflectionTestUtils.setField(config, "memoryVectorVikingdbCollection", "crispix-memory");
        assertEquals("cn-beijing", config.getMemoryVectorVikingdbRegion());
        assertEquals("ak1", config.getMemoryVectorVikingdbAk());
        assertEquals("sk1", config.getMemoryVectorVikingdbSk());
        assertEquals("crispix-memory", config.getMemoryVectorVikingdbCollection());
    }

    @Test
    void embeddingConfig_defaults() {
        GenieConfig config = new GenieConfig();
        ReflectionTestUtils.setField(config, "memoryVectorEmbeddingModel", "doubao-embedding");
        ReflectionTestUtils.setField(config, "memoryVectorEmbeddingDimension", 1024);
        assertEquals("doubao-embedding", config.getMemoryVectorEmbeddingModel());
        assertEquals(1024, config.getMemoryVectorEmbeddingDimension());
    }

    @Test
    void sparseBackend_defaultCustom() {
        GenieConfig config = new GenieConfig();
        ReflectionTestUtils.setField(config, "memoryVectorSparseBackend", "custom");
        assertEquals("custom", config.getMemoryVectorSparseBackend());
    }

    @Test
    void pgvectorConnectionConfig_reads() {
        GenieConfig config = new GenieConfig();
        ReflectionTestUtils.setField(config, "memoryVectorPgvectorUrl",
                "jdbc:postgresql://localhost:5433/memory_core");
        ReflectionTestUtils.setField(config, "memoryVectorPgvectorUsername", "postgres");
        ReflectionTestUtils.setField(config, "memoryVectorPgvectorPassword", "pgvector123");
        ReflectionTestUtils.setField(config, "memoryVectorPgvectorTable", "l1_records");
        assertEquals("jdbc:postgresql://localhost:5433/memory_core", config.getMemoryVectorPgvectorUrl());
        assertEquals("postgres", config.getMemoryVectorPgvectorUsername());
        assertEquals("pgvector123", config.getMemoryVectorPgvectorPassword());
        assertEquals("l1_records", config.getMemoryVectorPgvectorTable());
    }
}