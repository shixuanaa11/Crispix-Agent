package com.jd.genie.agent.context;

import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.enums.RoleType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ContextAssemblerTest {

    private final ContextAssembler assembler = new ContextAssembler();

    @Test
    void buildStaticSystemPrompt_staysByteIdenticalWhenVolatilePlaceholdersCleared() {
        String template = "You are Crispix.\nFiles: {{files}}\nTask: {{task_state}}\nPersona: {{user_persona}}\nScene: {{scene}}";

        String sys1 = assembler.buildStaticSystemPrompt(template, "\n<skills>s1</skills>");
        String sys2 = assembler.buildStaticSystemPrompt(template, "\n<skills>s1</skills>");

        assertEquals(sys1, sys2, "Static system prefix must stay identical across steps for Prefix KV Cache");
        assertFalse(sys1.contains("{{files}}"));
        assertFalse(sys1.contains("{{task_state}}"));
        assertTrue(sys1.contains("<skills>s1</skills>"));
    }

    @Test
    void assembleMessagesForLlm_doesNotMutatePersistedHistoryAndFiltersEphemeral() {
        List<Message> persisted = new ArrayList<>();
        persisted.add(Message.userMessage("帮我生成一张主图", null));
        persisted.add(Message.ephemeralUserMessage("旧的临时提示不应该出现"));
        persisted.add(Message.assistantMessage("正在处理", null));

        String tail = assembler.buildEphemeralTail("请继续下一步", "file1.png", true);
        List<Message> view = assembler.assembleMessagesForLlm(persisted, tail);

        assertEquals(3, persisted.size());
        assertEquals("帮我生成一张主图", persisted.get(0).getContent());

        assertEquals(3, view.size());
        assertEquals("帮我生成一张主图", view.get(0).getContent());
        assertEquals("正在处理", view.get(1).getContent());
        assertTrue(view.get(2).isEphemeral());
        assertEquals(RoleType.USER, view.get(2).getRole());
        assertTrue(view.get(2).getContent().contains("file1.png"));
        assertTrue(view.get(2).getContent().contains("请继续下一步"));
    }
}
