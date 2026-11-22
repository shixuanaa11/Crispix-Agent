package com.jd.genie.agent.memory.history.checkpoint;

import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.dto.tool.ToolCall;
import com.jd.genie.agent.enums.RoleType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ConversationCheckpointMessageCodecTest {

    @Test
    void roundTrip_preservesRoleContentAndToolCalls() {
        Message original = Message.fromToolCalls("思考中",
                List.of(ToolCall.builder()
                        .id("call-1")
                        .type("function")
                        .function(ToolCall.Function.builder()
                                .name("planning")
                                .arguments("{}")
                                .build())
                        .build()));
        original.setRole(RoleType.ASSISTANT);

        String json = ConversationCheckpointMessageCodec.serialize(List.of(original));
        List<Message> restored = ConversationCheckpointMessageCodec.deserialize(json);

        assertEquals(1, restored.size());
        assertEquals(RoleType.ASSISTANT, restored.get(0).getRole());
        assertEquals("思考中", restored.get(0).getContent());
        assertEquals(1, restored.get(0).getToolCalls().size());
        assertEquals("planning", restored.get(0).getToolCalls().get(0).getFunction().getName());
    }

    @Test
    void prepareForSave_filtersEphemeral() {
        List<Message> messages = List.of(
                Message.userMessage("真实用户", null),
                Message.ephemeralUserMessage("引导词"));

        List<Message> prepared = ConversationCheckpointMessageCodec.prepareForSave(messages, 200);

        assertEquals(1, prepared.size());
        assertEquals("真实用户", prepared.get(0).getContent());
    }

    @Test
    void deserialize_acceptsLowercaseRoleString() {
        String json = "[{\"role\":\"user\",\"content\":\"你好\"}]";
        List<Message> restored = ConversationCheckpointMessageCodec.deserialize(json);
        assertEquals(1, restored.size());
        assertEquals(RoleType.USER, restored.get(0).getRole());
        assertEquals("你好", restored.get(0).getContent());
    }

    @Test
    void ephemeralFlag_notRestoredFromJson() {
        String json = ConversationCheckpointMessageCodec.serialize(
                List.of(Message.userMessage("hello", null)));
        List<Message> restored = ConversationCheckpointMessageCodec.deserialize(json);
        assertFalse(restored.get(0).isEphemeral());
    }
}
