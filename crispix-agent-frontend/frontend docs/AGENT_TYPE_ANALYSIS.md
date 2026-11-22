# agentType 获取和处理流程分析

## 一、agentType 数据来源

### 1.1 SSE 实时消息
**位置**：`src/app/project/page.js:240-246`

```javascript
// 从 SSE 消息的 resultMap 中获取
const agentType = resultMap?.agentType;
const isReactType = agentType === '5'  // 字符串比较
```

**数据流**：
```
SSE 消息 → resultMap.agentType → isReactType 判断
```

**注释说明**：
- agentType 为 3 时，isReactType 为 false
- agentType 为 5 时，isReactType 为 true

**实际代码逻辑**：
- `agentType === '5'` → `isReactType = true`
- 其他值（包括 '3'）→ `isReactType = false`

### 1.2 历史消息
**位置**：`src/utils/history.js`

#### 1.2.1 新格式：messageSegments
```javascript
// segment: { sessionId, agentType, messages[] }
const agentType = segment?.agentType;
```

#### 1.2.2 旧格式：messages（扁平）
```javascript
// 从 user 消息中获取
const agentType = userMsg?.agentType ?? userMsg?.segment?.agentType;
```

#### 1.2.3 消息归一化
```javascript
// normalizeMessage 中
const agentType = m?.agentType ?? m?._segment?.agentType;
```

**数据流**：
```
后端 AppDetailVo
├── 新格式：messageSegments[].agentType
└── 旧格式：messages[].agentType 或 messages[].segment.agentType
    ↓
startNewChat() → agentType
    ↓
agentTypeToIsReactType(agentType) → isReactType
```

## 二、问题分析

### 2.1 映射逻辑矛盾

**SSE 实时消息**（project/page.js）：
```javascript
// 注释：agentType 为 3 时，isReactType 为 false
//        agentType 为 5 时，isReactType 为 true
const isReactType = agentType === '5'
// 实际：agentType === '5' → true，其他 → false
```

**历史消息**（history.js）：
```javascript
// 注释：3 → isReactType = true
//       5 → isReactType = false
static agentTypeToIsReactType(agentType) {
  const t = Number(agentType);
  if (t === 3) return true;   // ❌ 与 SSE 矛盾
  if (t === 5) return false;  // ❌ 与 SSE 矛盾
  return false;
}
```

### 2.2 问题影响

1. **时间轴布局不一致**：
   - SSE 消息：agentType = 5 → isReactType = true → 不显示左侧装饰（w-[30px]）
   - 历史消息：agentType = 5 → isReactType = false → 显示左侧装饰
   - **结果**：历史消息时间轴向右移动

2. **任务名称显示不一致**：
   - SSE 消息：agentType = 5 → isReactType = true → 不显示任务名称
   - 历史消息：agentType = 5 → isReactType = false → 显示任务名称
   - **结果**：历史消息可能显示"任务"两个字

### 2.3 agentType 获取失败的情况

**历史消息中**：
```javascript
const agentType = userMsg?.agentType ?? userMsg?.segment?.agentType;
// 如果都为空，agentType = undefined
```

**兜底逻辑**：
```javascript
static agentTypeToIsReactType(agentType) {
  const t = Number(agentType);  // undefined → NaN
  if (t === 3) return true;
  if (t === 5) return false;
  return false;  // NaN 会走到这里，返回 false
}
```

**问题**：如果 agentType 获取失败，默认返回 `false`，可能导致：
- 显示左侧装饰区域（时间轴向右移动）
- 显示任务名称（可能显示"任务"）

## 三、解决方案

### 3.1 统一映射逻辑

**根据 SSE 的注释和代码，正确的映射应该是**：
- agentType = 3 → isReactType = false（普通 react，不显示 plan/thought）
- agentType = 5 → isReactType = true（plan 模式，显示 plan/thought）

**修复 history.js 中的逻辑**：
```javascript
static agentTypeToIsReactType(agentType) {
  const t = Number(agentType);
  if (t === 3) return false;  // ✅ 修正：与 SSE 一致
  if (t === 5) return true;   // ✅ 修正：与 SSE 一致
  // 未知类型兜底：按非 react 处理（显示 plan/thought）
  return false;
}
```

### 3.2 改进 agentType 获取逻辑

**在 messagesToChats 中**：
```javascript
const startNewChat = (userMsg) => {
  // 优先从 segment 获取（新格式），其次从消息本身获取
  const agentType = userMsg?.segment?.agentType 
    ?? userMsg?.agentType 
    ?? segment?.agentType;  // 如果 segment 在外部作用域可用
  
  // 如果还是获取不到，尝试从后续消息中获取
  // 或者从 appDetail 中获取全局 agentType
};
```

### 3.3 添加调试日志

在关键位置添加日志，便于排查：
```javascript
console.log('agentType 获取:', {
  fromUserMsg: userMsg?.agentType,
  fromSegment: userMsg?.segment?.agentType,
  final: agentType,
  isReactType: HistoryMessageTransformer.agentTypeToIsReactType(agentType)
});
```

## 四、数据流总结

### SSE 实时消息
```
SSE 消息
  ↓
resultMap.agentType (字符串 '3' 或 '5')
  ↓
isReactType = agentType === '5'
  ↓
handleTaskData(currentChat, !isReactType, ...)
```

### 历史消息
```
后端 AppDetailVo
  ├── messageSegments[].agentType
  └── messages[].agentType
      ↓
appDetailToChats()
  ├── segmentToChats() → segment.agentType
  └── messagesToChats() → userMsg.agentType
      ↓
startNewChat()
  ↓
agentTypeToIsReactType(agentType) → isReactType
  ↓
historyMessagesToTasks(..., !isReactType)
```

## 五、修复步骤

1. ✅ 修正 `agentTypeToIsReactType` 的映射逻辑（与 SSE 一致）
2. ✅ 改进 agentType 获取逻辑（多层级兜底）
3. ✅ 添加调试日志（便于排查问题）
4. ✅ 统一字符串/数字类型处理（确保比较正确）

