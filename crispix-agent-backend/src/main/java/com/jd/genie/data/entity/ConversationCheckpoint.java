package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Agent conversation 级短期记忆 checkpoint，对应 {@code conversation_checkpoint} 表。
 *
 * <p>与产品历史表分离，仅供 {@code HistoryHydrator} hydrate 使用。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("conversation_checkpoint")
public class ConversationCheckpoint implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    private String conversationId;

    private String messagesJson;

    private Integer messageCount;

    private String lastSessionId;

    private Integer turnCount;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
