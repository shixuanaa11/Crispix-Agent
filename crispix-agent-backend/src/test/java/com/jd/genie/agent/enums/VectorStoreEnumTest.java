package com.jd.genie.agent.enums;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link vectorStore} 枚举选路测试：验证分配器对 yml provider 值的匹配（大小写不敏感）。
 */
class VectorStoreEnumTest {

    @Test
    void fromValue_matchesSqlite() {
        assertEquals(vectorStore.SQLITE, vectorStore.fromValue("sqlite"));
        assertEquals(vectorStore.SQLITE, vectorStore.fromValue("SQLITE"));
    }

    @Test
    void fromValue_matchesVikingdbCaseInsensitive() {
        // yml 可能写 vikingdb（全小写）或 vikingDB（枚举字面量），都应匹配
        assertEquals(vectorStore.VIKINGDB, vectorStore.fromValue("vikingdb"));
        assertEquals(vectorStore.VIKINGDB, vectorStore.fromValue("vikingDB"));
        assertEquals(vectorStore.VIKINGDB, vectorStore.fromValue("VIKINGDB"));
    }

    @Test
    void fromValue_matchesPgvector() {
        assertEquals(vectorStore.PGVECTOR, vectorStore.fromValue("pgvector"));
        assertEquals(vectorStore.PGVECTOR, vectorStore.fromValue("PGVector"));
    }

    @Test
    void fromValue_unknownReturnsNull() {
        assertNull(vectorStore.fromValue("mysql"));
        assertNull(vectorStore.fromValue(null));
        assertNull(vectorStore.fromValue(""));
    }

    @Test
    void matches_behavior() {
        assertTrue(vectorStore.VIKINGDB.matches("vikingDB"));
        assertFalse(vectorStore.SQLITE.matches("vikingdb"));
    }
}