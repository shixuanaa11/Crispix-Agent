# SSE 渲染 Task 列表 vs History Task 逻辑分析

## 一、SSE 实时消息构建 Task 列表的流程

### 1.1 数据流
```
SSE 消息流 → combineData() → multiAgent.tasks[] → handleTaskData() → chat.tasks[]
```

### 1.2 关键步骤

#### Step 1: SSE 消息接收 (`project/page.js`)
- SSE 消息通过 `querySSE` 接收
- `handleMessage` 处理每条消息
- 调用 `combineData(resultMap.eventData, currentChat)` 处理消息

#### Step 2: combineData 处理 (`utils/chat.js`)
```javascript
// 根据 messageType 分发处理
switch (eventData.messageType) {
  case "plan": handlePlanMessage()      // 处理计划
  case "plan_thought": handlePlanThoughtMessage()  // 处理计划思考
  case "task": handleTaskMessage()      // 处理任务消息 ⭐
}
```

#### Step 3: handleTaskMessage 构建 multiAgent.tasks (`utils/chat.js:66-77`)
```javascript
// multiAgent.tasks 结构：二维数组
// [
//   [task1_tool1, task1_tool2, ...],  // 任务组1
//   [task2_tool1, task2_tool2, ...],  // 任务组2
// ]
// 每个元素是一个工具调用对象，包含：taskId, messageType, resultMap 等

// 关键逻辑：
// 1. 根据 taskId 找到对应的任务组（taskIndex）
// 2. 根据 messageId 找到对应的工具（toolIndex）
// 3. 如果不存在，创建新的任务组或工具项
// 4. 如果存在，更新现有工具项
```

**关键点：**
- `multiAgent.tasks` 是**二维数组**，按 `taskId` 分组
- 每个任务组是一个数组，包含该任务下的所有工具调用
- 工具调用按 `messageId` 去重和更新

#### Step 4: handleTaskData 转换为 chat.tasks (`utils/chat.js:485-590`)
```javascript
// 输入：multiAgent.tasks (二维数组，每个元素是工具对象)
// 输出：chat.tasks (二维数组，每个元素是 {task: 'xxx', children: []})

// 关键逻辑：
validTasks.forEach((taskGroup, groupIndex) => {
  taskGroup.forEach((task, taskIndex) => {
    if (task.messageType === "task") {
      // 创建新的任务项
      chatList[groupIndex].push({
        ...task,
        task: task.task,
        hidden: false,
        children: [],
      });
    } else if (task?.messageType !== "result") {
      // 添加到当前任务项的 children
      chatList[groupIndex]?.at(-1)?.children.push(processedInfo);
    }
    
    // result 类型单独处理，不添加到 tasks 中
    if (task?.messageType === "result") {
      conclusion = task;  // 提取为 conclusion
    }
  });
});
```

**关键点：**
1. **result 类型不进入 tasks**：`result` 消息会被提取为 `conclusion`，不添加到 `chat.tasks` 中
2. **task 类型创建新任务项**：`messageType === "task"` 时创建新的任务项
3. **其他类型添加到 children**：`tool_thought`、`image` 等添加到当前任务项的 `children` 中
4. **TOOL_TYPES 用于 taskList**：`tool_result`、`image`、`report` 等会被添加到 `taskList`（用于其他用途）

### 1.3 最终数据结构
```javascript
chat.tasks = [
  [  // 任务组1
    {
      task: "任务名称",
      hidden: false,
      children: [
        { messageType: "tool_thought", ... },
        { messageType: "image", ... },
        ...
      ]
    }
  ],
  [  // 任务组2
    ...
  ]
]

chat.conclusion = { messageType: "result", ... }  // result 单独提取
```

---

## 二、History 消息构建 Task 列表的流程

### 2.1 数据流
```
后端 messages[] → messagesToChats() → historyMessagesToTasks() → chat.tasks[]
```

### 2.2 关键步骤

#### Step 1: messagesToChats 处理 (`utils/history.js:75-137`)
```javascript
// 将扁平的消息列表按 user 消息分段
// 每个 chat 对象包含：
// - query: 用户消息
// - historyMessages: 所有 assistant/tool 消息
// - tasks: [] (初始为空)
```

#### Step 2: extractChatMetadata 提取元数据 (`utils/history.js:615-650`)
```javascript
// 从 historyMessages 中提取：
// - plan: planPayload
// - thought: plan_thought 的 thoughtText
// - conclusion: result 类型的消息
// - planList: plan 转换后的列表
```

#### Step 3: historyMessagesToTasks 构建 tasks (`utils/history.js:473-612`)
```javascript
// 输入：historyMessages (扁平数组)
// 输出：chat.tasks (二维数组，格式与 SSE 一致)

// 关键逻辑：
// 1. 过滤 TASK_RELATED_TYPES 消息
// 2. 按 taskId 分组（如果没有 taskId，按顺序分组）
// 3. 转换为 tasks 结构
```

**关键点：**
1. **过滤消息类型**：只处理 `TASK_RELATED_TYPES` 中的消息
   ```javascript
   const TASK_RELATED_TYPES = [
     'task', 'tool_result', 'tool_thought', 'image', 
     'image_ocr', 'prompt_opt_tool', 'knowledge', 
     'report', 'task_summary'
   ];
   // ⚠️ 注意：不包含 'result' 和 'plan'
   ```

2. **按 taskId 分组**：如果没有 `taskId`，使用默认分组策略
   ```javascript
   const taskId = msg?.taskId 
     || msg?.taskPayload?.taskId 
     || msg?.toolPayload?.taskId
     || `default-task-${Math.floor(index / 10)}`;
   ```

3. **构建 resultMap**：从不同的 payload 中提取数据
   ```javascript
   // toolPayload → resultMap
   // taskPayload → resultMap
   // 确保有 isFinal: true (历史消息都是最终状态)
   ```

4. **创建任务项结构**：
   ```javascript
   if (messageType === 'task') {
     // 创建新任务项
     currentTaskItem = {
       task: msg?.taskPayload?.taskText || '任务',
       hidden: false,
       children: [],
     };
   } else {
     // 添加到当前任务项的 children
     currentTaskItem.children.push(processedInfo);
   }
   ```

### 2.3 与 SSE 的差异

| 方面 | SSE | History |
|------|-----|---------|
| **数据来源** | 实时流式消息 | 后端返回的完整消息列表 |
| **taskId 获取** | 从 eventData.taskId | 从多个位置尝试获取 |
| **result 处理** | 明确不进入 tasks | 也不进入 tasks（在 TASK_RELATED_TYPES 中排除） |
| **分组策略** | 按 taskId 实时分组 | 按 taskId 分组，无则按顺序 |
| **resultMap 构建** | 从 resultMap 直接使用 | 需要从 payload 中提取并构建 |

---

## 三、MessageList 渲染逻辑

### 3.1 buildMessageItems 构建顺序 (`MessageList.js:518-595`)
```javascript
items = [
  user 消息,           // chat.query
  historyMessages,     // 过滤后的历史消息（已排除 tasks 相关）
  tip,                 // chat.tip
  thought,             // chat.thought (plan_thought 提取)
  plan,                // chat.planList
  tasks,               // chat.tasks (时间轴) ⭐
  conclusion,          // chat.conclusion (result 提取) ⭐
]
```

### 3.2 关键点

1. **historyMessages 过滤** (`history.js:401-417`)
   - 过滤掉 `TASK_RELATED_TYPES` 中的消息（避免与 tasks 重复）
   - 过滤掉 `plan_thought`（会被提取为 thought）
   - 保留 `result`（作为 conclusion 单独渲染）

2. **tasks 渲染** (`MessageList.js:568-580`)
   ```javascript
   if(chat.tasks.length) {
     items.push({
       key: 'tasks',
       role: 'tasks',
       content: <TimeLine chat={chat} ... />
     });
   }
   ```

3. **TimeLine 组件结构** (`MessageList.js:283-348`)
   ```javascript
   // chat.tasks 是二维数组
   chat.tasks.map((taskGroup, i) => {
     // taskGroup 是任务组数组
     taskGroup.map((taskItem, j) => {
       // taskItem 是 {task: 'xxx', children: []}
       // 渲染任务名称和 children 中的工具项
     });
   });
   ```

---

## 四、问题分析

### 4.1 当前问题
- **result 被渲染两次**：
  1. 在 `historyMessages` 中作为 `conclusion` role 渲染
  2. 可能在 `tasks` 中也被渲染（如果进入了 tasks）

### 4.2 根本原因
1. **historyMessagesToTasks 可能包含了 result**：
   - 虽然 `TASK_RELATED_TYPES` 中不包含 `result`
   - 但如果消息没有正确的 `messageType`，可能被误处理

2. **historyMessagesToBubbleItems 保留了 result**：
   - `result` 类型被保留，会作为 `conclusion` 渲染
   - 但如果 `result` 也进入了 `tasks`，就会重复

### 4.3 解决方案建议

1. **确保 result 不进入 tasks**：
   ```javascript
   // 在 historyMessagesToTasks 中明确排除 result
   const taskMessages = messages.filter(m => 
     TASK_RELATED_TYPES.includes(m?.messageType) 
     && m?.messageType !== 'result'  // 明确排除
   );
   ```

2. **确保 result 只渲染一次**：
   - 在 `historyMessagesToBubbleItems` 中保留 `result`
   - 在 `historyMessagesToTasks` 中排除 `result`
   - 在 `buildMessageItems` 中，`result` 只作为 `conclusion` 渲染一次

3. **检查 messageType 映射**：
   - 确保后端返回的消息有正确的 `messageType`
   - 确保 `normalizeMessage` 正确映射了 `messageType`

---

## 五、数据结构对比

### SSE 构建的 chat.tasks
```javascript
[
  [
    {
      task: "任务名称",
      hidden: false,
      children: [
        { messageType: "tool_thought", taskId: "xxx", resultMap: {...} },
        { messageType: "image", taskId: "xxx", resultMap: {...} },
      ]
    }
  ]
]
// ⚠️ result 类型不在这里，在 chat.conclusion 中
```

### History 构建的 chat.tasks
```javascript
// 应该与 SSE 结构完全一致
[
  [
    {
      task: "任务名称",
      hidden: false,
      children: [
        { messageType: "tool_thought", taskId: "xxx", resultMap: {...} },
        { messageType: "image", taskId: "xxx", resultMap: {...} },
      ]
    }
  ]
]
// ⚠️ result 类型也不应该在这里
```

---

## 六、调试建议

1. **打印关键数据**：
   ```javascript
   console.log('historyMessages:', chat.historyMessages);
   console.log('tasks:', chat.tasks);
   console.log('conclusion:', chat.conclusion);
   ```

2. **检查 messageType**：
   ```javascript
   chat.historyMessages.forEach(m => {
     console.log('messageType:', m.messageType, 'id:', m.id);
   });
   ```

3. **检查过滤逻辑**：
   ```javascript
   // 在 historyMessagesToBubbleItems 中
   console.log('过滤前:', messages.length);
   console.log('过滤后:', filtered.length);
   ```

