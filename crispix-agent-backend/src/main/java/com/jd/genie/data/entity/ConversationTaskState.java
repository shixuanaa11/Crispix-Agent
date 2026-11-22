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
 * 会话任务进度快照，对应 {@code conversation_task_state} 表。
 *
 * <p>注入 {@code {{task_state}}} 时只读此表；内容由写路径从 events 渲染后 upsert。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("conversation_task_state")
public class ConversationTaskState implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    private String conversationId;

    private String taskState;

    private LocalDateTime updatedAt;
}
