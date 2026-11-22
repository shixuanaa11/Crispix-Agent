## 接入点与目标
- 在 `BaseAgentResponseHandler` 中已存在持久化调用入口：`persistFinal(request, agentResponse, agentResponse.getResult())`，仅在最终事件触发（`isFinal=true` 且 `result!=null`）时执行，参考 `src/main/java/com/jd/genie/handler/BaseAgentResponseHandler.java:138-145`。
- 完成 `MessagePersistenceService` 的接口与实现，按 `messageType` 将最终结果分流至对应载荷表，并创建一条 `ChatMessage` 记录进行统一索引。

## 接口与实现
- 新增接口：`com.jd.genie.service.MessagePersistenceService`
  - 方法：`void persistFinal(AgentRequest request, AgentResponse response, String finalResult)`
- 新增实现：`com.jd.genie.service.impl.MessagePersistenceServiceImpl`
  - `@Service` 注入数据层服务（已存在）：
    - `ChatMessageService`
    - `MessagePlanService`
    - `MessageTaskService`
    - `MessageTaskSummaryService`
    - `MessagePlanThoughtService`
    - `MessageToolThoughtService`
    - `PictureService`（当 `messageType=image` 时占位调用）
  - `@Transactional` 保证载荷与消息记录一致落库；异常记录日志。

## 分流与字段映射规则
- `sessionId`：使用 `request.getRequestId()`（现有代码将会话与请求绑定，参考 `src/main/java/com/jd/genie/controller/GenieController.java:129`）。
- `messageId`：`response.getMessageId()`；`agentType`：`request.getAgentType()`；`role` 固定 `assistant`；`createdAt` 取当前时间。
- `messageType` → 载荷表/字段：
  - `plan_thought` → `message_plan_thought`：`thoughtText = response.getPlanThought()`
  - `plan` → `message_plan`：从 `response.getPlan()` 填充 `title/stages/steps/stepStatus/notes`（可经 `AgentResponse.formatSteps` 规整）
  - `task` → `message_task`：`taskText = response.getTask()`（如为空则写入 `finalResult`）
  - `task_summary` → `message_task_summary`：`taskSummary = response.getTaskSummary()`，`fileListJson` 可取 `response.getResult()` 或 `response.getResultMap()` 的 JSON（按现有数据实际选择，先占位）
  - `tool_thought` → `message_tool_thought`：`thoughtText = response.getToolThought()`
  - `tool_result`：在 `BaseAgentResponseHandler` 已映射为 `image` 或 `task`（参考同文件 `case "tool_result"`），因此本服务只处理结果 `image/task`。
  - `image`：如 `response.getImageUrl()` 存在，调用 `PictureService` 保存图片基础信息并返回 `fileId`（此处仅写占位注释，不做具体实现）
  - 其他（如 `file/html/result`）：统一以 `message_task` 或直接作为文本型载荷保存（占位注释）。
- 保存流程：
  1. 按 `messageType` 构造并保存载荷实体（通过对应 `*Service.save(entity)`）。
  2. 取载荷主键 `payloadId`（MyBatisFlex 保存后会回填实体自增主键）。
  3. 保存 `ChatMessage`：`sessionId/messageId/agentType/messageType/payloadId/createdAt` 等。
  4. 如需 `sessionOrder/parentMessageId`，先占位注释，后续由流控或数据层计算。

## 代码草图
- 接口
```java
package com.jd.genie.service;

public interface MessagePersistenceService {
    void persistFinal(AgentRequest request, AgentResponse response, String finalResult);
}
```
- 实现（核心分流逻辑精简示例，数据层调用以注释占位）

```java
package com.jd.genie.service.impl;

import com.jd.genie.data.Service.*;
import com.jd.genie.data.Service.entity.*;
import com.jd.genie.service.MessagePersistenceService;
import com.jd.genie.model.req.AgentRequest;
import com.jd.genie.model.response.AgentResponse;
import com.jd.genie.entity.*;
import com.jd.genie.dateService.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import jakarta.annotation.Resource;

import java.time.LocalDateTime;

@Service
public class MessagePersistenceServiceImpl implements MessagePersistenceService {
  @Resource
  private ChatMessageService chatMessageService;
  @Resource
  private MessagePlanService messagePlanService;
  @Resource
  private MessageTaskService messageTaskService;
  @Resource
  private MessageTaskSummaryService messageTaskSummaryService;
  @Resource
  private MessagePlanThoughtService messagePlanThoughtService;
  @Resource
  private MessageToolThoughtService messageToolThoughtService;
  @Resource
  private PictureService pictureService; // 图片保存占位

  @Override
  @Transactional(rollbackFor = Exception.class)
  public void persistFinal(AgentRequest request, AgentResponse resp, String finalResult) {
    String sessionId = request.getRequestId();
    String messageType = resp.getMessageType();
    String messageId = resp.getMessageId();
    Long payloadId = null;

    switch (messageType) {
      case "plan_thought": {
        MessagePlanThought e = MessagePlanThought.builder()
                .sessionId(sessionId).messageId(messageId)
                .thoughtText(resp.getPlanThought())
                .createdAt(LocalDateTime.now()).build();
        // messagePlanThoughtService.save(e);
        // payloadId = e.getId();
        break;
      }
      case "plan": {
        AgentResponse.Plan p = resp.getPlan();
        if (p != null) p = AgentResponse.formatSteps(p);
        MessagePlan e = MessagePlan.builder()
                .sessionId(sessionId).messageId(messageId)
                .title(p != null ? p.getTitle() : null)
                .stages(p != null ? String.valueOf(p.getStages()) : null)
                .steps(p != null ? String.valueOf(p.getSteps()) : null)
                .stepStatus(p != null ? String.valueOf(p.getStepStatus()) : null)
                .notes(p != null ? String.valueOf(p.getNotes()) : null)
                .createdAt(LocalDateTime.now()).build();
        // messagePlanService.save(e);
        // payloadId = e.getId();
        break;
      }
      case "task": {
        MessageTask e = MessageTask.builder()
                .sessionId(sessionId).messageId(messageId)
                .taskText(resp.getTask() != null ? resp.getTask() : finalResult)
                .createdAt(LocalDateTime.now()).build();
        // messageTaskService.save(e);
        // payloadId = e.getId();
        break;
      }
      case "task_summary": {
        MessageTaskSummary e = MessageTaskSummary.builder()
                .sessionId(sessionId).messageId(messageId)
                .taskSummary(resp.getTaskSummary())
                .fileListJson(resp.getResult())
                .createdAt(LocalDateTime.now()).build();
        // messageTaskSummaryService.save(e);
        // payloadId = e.getId();
        break;
      }
      case "tool_thought": {
        MessageToolThought e = MessageToolThought.builder()
                .sessionId(sessionId).messageId(messageId)
                .thoughtText(resp.getToolThought())
                .createdAt(LocalDateTime.now()).build();
        // messageToolThoughtService.save(e);
        // payloadId = e.getId();
        break;
      }
      case "image": {
        String imageUrl = resp.getImageUrl();
        // 若需入库图片，调用 pictureService.uploadPicture(...) 或对应保存方法（占位）
        // String fileId = pictureService.saveFromUrl(imageUrl);
        break;
      }
      default: {
        MessageTask e = MessageTask.builder()
                .sessionId(sessionId).messageId(messageId)
                .taskText(finalResult)
                .createdAt(LocalDateTime.now()).build();
        // messageTaskService.save(e);
        // payloadId = e.getId();
      }
    }

    ChatMessage cm = ChatMessage.builder()
            .sessionId(sessionId)
            .messageId(messageId)
            .role("assistant")
            .agentType(request.getAgentType())
            .messageType(messageType)
            .payloadId(payloadId)
            .createdAt(LocalDateTime.now())
            .build();
    // conversationMessageService.save(cm);
  }
}
```

## 事务与异常处理
- 在实现类方法上使用 `@Transactional(rollbackFor = Exception.class)`，确保载荷与消息记录一致回滚。
- 异常集中日志记录；如需重试策略后续在服务层引入。

## 验证与回归
- 手工验证：发起一次 `isFinal=true` 的响应流，确认对应 `message_*` 与 `message` 表记录生成；`BaseAgentResponseHandler` 的调用路径已联通。
- 单元测试（可选后续）：对各 `messageType` 构造 `AgentResponse`，断言分流与字段映射。

## 代码引用
- `BaseAgentResponseHandler` 触发点：`src/main/java/com/jd/genie/handler/BaseAgentResponseHandler.java:138-145`
- 会话绑定：`src/main/java/com/jd/genie/controller/GenieController.java:129`