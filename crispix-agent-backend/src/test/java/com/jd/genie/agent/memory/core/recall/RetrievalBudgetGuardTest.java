package com.jd.genie.agent.memory.core.recall;

import com.jd.genie.agent.agent.AgentContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RetrievalBudgetGuardTest {

    private final RetrievalBudgetGuard guard = new RetrievalBudgetGuard();

    @Test
    void allowsUpToThreeCallsPerTurn() {
        AgentContext ctx = AgentContext.builder().requestId("r1").sessionId("s1").build();
        assertTrue(guard.tryConsume(ctx).isEmpty());
        assertTrue(guard.tryConsume(ctx).isEmpty());
        assertTrue(guard.tryConsume(ctx).isEmpty());
        assertEquals(3, ctx.getRetrievalCallCount());

        var blocked = guard.tryConsume(ctx);
        assertTrue(blocked.isPresent());
        assertTrue(blocked.get().contains("检索预算已用完"));
    }

    @Test
    void rejectsNullContext() {
        assertTrue(guard.tryConsume(null).isPresent());
    }
}
