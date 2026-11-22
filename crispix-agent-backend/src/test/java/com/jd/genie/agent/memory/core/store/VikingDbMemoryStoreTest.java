package com.jd.genie.agent.memory.core.store;

import com.jd.genie.agent.memory.core.store.retrieve.VikingDbMemoryStore;
import com.jd.genie.agent.embedding.EmbeddingClient;
import com.jd.genie.agent.memory.vector.sparse.SparseBM25Encoder;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.manager.vector.VikingDbManager;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * P2 VikingDbMemoryStore 单元测试。
 *
 * <p>验证 provider 标识、空参防御、以及 upsert/search 对 {@link VikingDbManager} 的委托编排。
 * 线上真实调用依赖 AK/SK 与网络，由集成测试覆盖。
 */
class VikingDbMemoryStoreTest {

    private final GenieConfig config = mock(GenieConfig.class);
    private final EmbeddingClient embedding = new EmbeddingClient() {
        @Override
        public float[] embed(String text) {
            return new float[]{0.1f, 0.2f, 0.3f};
        }

        @Override
        public float[][] embedBatch(String[] texts) {
            return new float[0][0];
        }

        @Override
        public int dimension() {
            return 3;
        }
    };
    private final SparseBM25Encoder sparse = new SparseBM25Encoder(config);
    private final VikingDbManager manager = mock(VikingDbManager.class);

    private VikingDbMemoryStore store() {
        when(config.getMemoryVectorProvider()).thenReturn("vikingdb");
        when(manager.collectionName()).thenReturn("crispix-memory");
        return new VikingDbMemoryStore(config, embedding, sparse, manager);
    }

    @Test
    void provider_returnsVikingdb() {
        assertEquals("vikingdb", store().provider());
    }

    @Test
    void upsert_nullArgs_returnsNull() {
        VikingDbMemoryStore store = store();
        assertNull(store.upsert(null, "persona", "内容", Map.of()));
        assertNull(store.upsert("ws", null, "内容", Map.of()));
        assertNull(store.upsert("ws", "persona", null, Map.of()));
    }

    @Test
    void upsert_delegatesToManagerAndReturnsRecordId() {
        when(manager.upsertData(anyString(), anyMap())).thenReturn(true);
        VikingDbMemoryStore store = store();
        String recordId = store.upsert("ws", "persona", "内容",
                Map.of("recordId", "l1_x", "priority", 5));
        assertEquals("l1_x", recordId);
        verify(manager).upsertData(anyString(), anyMap());
    }

    @Test
    void upsert_managerFailure_returnsNull() {
        when(manager.upsertData(anyString(), anyMap())).thenReturn(false);
        VikingDbMemoryStore store = store();
        assertNull(store.upsert("ws", "persona", "内容", Map.of("recordId", "l1_x")));
    }

    @Test
    void search_blankQuery_returnsEmpty() {
        VikingDbMemoryStore store = store();
        assertTrue(store.search("ws", "", 5).isEmpty());
        assertTrue(store.search("ws", null, 5).isEmpty());
        assertTrue(store.searchKeyword("ws", "  ", 5).isEmpty());
    }

    @Test
    void search_delegatesHybridToManager() {
        when(manager.searchHybrid(anyString(), anyString(), anyInt(), any(), any()))
                .thenReturn(List.of());
        VikingDbMemoryStore store = store();
        assertTrue(store.search("ws", "健身", 5).isEmpty());
        verify(manager).searchHybrid(anyString(), anyString(), anyInt(), any(), any());
    }

    @Test
    void searchKeyword_delegatesSparseOnlyToManager() {
        when(manager.searchSparseOnly(anyString(), anyString(), anyInt(), any()))
                .thenReturn(List.of());
        VikingDbMemoryStore store = store();
        assertTrue(store.searchKeyword("ws", "健身", 5).isEmpty());
        verify(manager).searchSparseOnly(anyString(), anyString(), anyInt(), any());
    }

    @Test
    void fieldConstants_alignWithMemorySchema() {
        assertEquals("record_id", VikingDbMemoryStore.Field.RECORD_ID);
        assertEquals("workspace_id", VikingDbMemoryStore.Field.WORKSPACE_ID);
        assertEquals("content", VikingDbMemoryStore.Field.CONTENT);
        assertEquals("dense_vector", VikingDbMemoryStore.Field.DENSE_VECTOR);
        assertEquals("sparse_vector", VikingDbMemoryStore.Field.SPARSE_VECTOR);
    }

    @Test
    void deleteByWorkspace_nullWorkspace_noop() {
        VikingDbMemoryStore store = store();
        store.deleteByWorkspace(null, "persona"); // 不应抛异常
        store.closeWorkspace("ws");               // 生命周期钩子不应抛异常
    }

    @Test
    void deleteByWorkspace_delegatesToManager() {
        VikingDbMemoryStore store = store();
        store.deleteByWorkspace("ws", "persona");
        verify(manager).deleteByWorkspace("crispix-memory", "ws", "persona");
    }
}