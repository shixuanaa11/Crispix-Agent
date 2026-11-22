package com.jd.genie.agent.memory.pipeline;

import com.jd.genie.agent.dto.Memory;
import com.jd.genie.agent.memory.core.store.record.MemoryRecordStore;
import com.jd.genie.config.GenieConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * P3 验证：TurnIndexResolver fallback 从 core-L0 数据本体（经 MemoryRecordStore）解析轮次序号。
 */
@ExtendWith(MockitoExtension.class)
class TurnIndexResolverTest {

    @Mock
    private GenieConfig genieConfig;
    @Mock
    private MemoryRecordStore recordStore;

    @Test
    void memoryEnabled_resolvesFromCoreL0() {
        when(genieConfig.isMemoryEnabled()).thenReturn(true);
        when(recordStore.countL0BySessionAndRole("u-1", "sess-1", "user")).thenReturn(3);

        TurnIndexResolver resolver = new TurnIndexResolver(genieConfig, recordStore);
        int turnIndex = resolver.resolve("sess-1", "u-1", null);

        assertEquals(4, turnIndex, "3 条历史 user → 当前应为第 4 轮");
        verify(recordStore).countL0BySessionAndRole("u-1", "sess-1", "user");
        System.out.println("[P3] TurnIndex 从 core-L0 数据本体解析 OK");
    }

    @Test
    void anonymousUserFallsBackToSessionKey() {
        when(genieConfig.isMemoryEnabled()).thenReturn(true);
        when(recordStore.countL0BySessionAndRole("sess-2", "sess-2", "user")).thenReturn(0);

        TurnIndexResolver resolver = new TurnIndexResolver(genieConfig, recordStore);
        int turnIndex = resolver.resolve("sess-2", null, null);

        assertEquals(1, turnIndex);
        // 匿名用户：workspaceId 回退 sessionId
        verify(recordStore).countL0BySessionAndRole("sess-2", "sess-2", "user");
        System.out.println("[P3] TurnIndex 匿名用户回退 sessionId OK");
    }

    @Test
    void memoryDisabled_returnsOneWithoutCoreAccess() {
        when(genieConfig.isMemoryEnabled()).thenReturn(false);

        TurnIndexResolver resolver = new TurnIndexResolver(genieConfig, recordStore);
        int turnIndex = resolver.resolve("sess-3", "u-3", null);

        assertEquals(1, turnIndex);
        verify(recordStore, never()).countL0BySessionAndRole(anyString(), anyString(), anyString());
        System.out.println("[P3] memory 关闭时直接返回 1（零 core 访问）OK");
    }

    @Test
    void memoryPresent_usesMemoryPriority() {
        Memory memory = new Memory();
        memory.getMessages().add(message("user"));
        memory.getMessages().add(message("assistant"));
        memory.getMessages().add(message("user"));

        TurnIndexResolver resolver = new TurnIndexResolver(genieConfig, recordStore);
        int turnIndex = resolver.resolve("sess-4", "u-4", memory);

        assertEquals(3, turnIndex, "2 条历史 user → 第 3 轮");
        verify(recordStore, never()).countL0BySessionAndRole(anyString(), anyString(), anyString());
        System.out.println("[P3] Memory 优先解析 OK");
    }

    private com.jd.genie.agent.dto.Message message(String role) {
        com.jd.genie.agent.enums.RoleType roleType = "user".equals(role)
                ? com.jd.genie.agent.enums.RoleType.USER
                : com.jd.genie.agent.enums.RoleType.ASSISTANT;
        return com.jd.genie.agent.dto.Message.builder()
                .role(roleType)
                .content("msg")
                .build();
    }
}