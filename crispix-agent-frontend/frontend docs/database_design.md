# 工具历史记录数据库设计方案

## 📋 需求分析

1. **多工具支持**：不同工具有不同的参数和返回结果
2. **历史记录存储**：保存用户的输入参数和输出结果
3. **列表总览**：用户可以查看所有历史记录
4. **详情查看**：点击详情可以查看完整的历史数据

## 🗄️ 数据库设计方案

### 方案一：JSON 存储方案（推荐）

**优点**：
- 灵活性强，易于扩展
- 实现简单，开发效率高
- 适合参数和返回结果差异大的场景

**缺点**：
- JSON 字段查询性能相对较低（但可以通过索引优化）
- 数据验证需要在应用层完成

#### 表结构设计

```sql
-- 1. 工具表
CREATE TABLE `tools` (
  `id` VARCHAR(50) PRIMARY KEY COMMENT '工具ID，如 enhance, super-resolution',
  `name` VARCHAR(100) NOT NULL COMMENT '工具名称',
  `description` TEXT COMMENT '工具描述',
  `category` VARCHAR(50) COMMENT '工具分类',
  `icon` VARCHAR(100) COMMENT '图标标识',
  `status` TINYINT DEFAULT 1 COMMENT '状态：1-启用，0-禁用',
  `created_at` DATETIME DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  INDEX `idx_category` (`category`),
  INDEX `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工具表';

-- 2. 工具历史记录表（核心表）
CREATE TABLE `tool_history` (
  `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
  `user_id` BIGINT NOT NULL COMMENT '用户ID',
  `tool_id` VARCHAR(50) NOT NULL COMMENT '工具ID',
  `task_id` VARCHAR(100) COMMENT '任务ID（如果使用异步任务）',
  `status` TINYINT DEFAULT 0 COMMENT '状态：0-处理中，1-成功，2-失败',
  `error_message` TEXT COMMENT '错误信息（如果失败）',
  
  -- 输入参数（JSON 格式）
  `input_params` JSON NOT NULL COMMENT '输入参数，JSON格式存储',
  
  -- 输出结果（JSON 格式）
  `output_result` JSON COMMENT '输出结果，JSON格式存储',
  
  -- 常用字段（便于查询和统计）
  `input_file_count` INT DEFAULT 0 COMMENT '输入文件数量',
  `output_file_count` INT DEFAULT 0 COMMENT '输出文件数量',
  `processing_time` INT COMMENT '处理耗时（秒）',
  
  `created_at` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  
  INDEX `idx_user_id` (`user_id`),
  INDEX `idx_tool_id` (`tool_id`),
  INDEX `idx_status` (`status`),
  INDEX `idx_created_at` (`created_at`),
  INDEX `idx_user_tool` (`user_id`, `tool_id`),
  -- JSON 字段索引（MySQL 5.7+）
  INDEX `idx_input_file_count` ((CAST(`input_params`->'$.fileId' AS CHAR(255)))),
  FOREIGN KEY (`tool_id`) REFERENCES `tools`(`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工具历史记录表';

-- 3. 工具历史文件关联表（可选，用于管理文件）
CREATE TABLE `tool_history_files` (
  `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
  `history_id` BIGINT NOT NULL COMMENT '历史记录ID',
  `file_type` TINYINT NOT NULL COMMENT '文件类型：1-输入文件，2-输出文件',
  `file_id` VARCHAR(100) NOT NULL COMMENT '文件ID',
  `file_url` VARCHAR(500) COMMENT '文件URL',
  `file_name` VARCHAR(255) COMMENT '文件名',
  `file_size` BIGINT COMMENT '文件大小（字节）',
  `file_format` VARCHAR(20) COMMENT '文件格式',
  `sort_order` INT DEFAULT 0 COMMENT '排序顺序',
  `created_at` DATETIME DEFAULT CURRENT_TIMESTAMP,
  
  INDEX `idx_history_id` (`history_id`),
  INDEX `idx_file_type` (`file_type`),
  FOREIGN KEY (`history_id`) REFERENCES `tool_history`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工具历史文件关联表';
```

#### JSON 字段示例

**input_params 示例**：

```json
// enhance 工具
{
  "fileId": "file_123456",
  "scale": "2",
  "format": "original",
  "quality": 90
}

// super-resolution 工具
{
  "fileIds": ["file_111", "file_222"],
  "mode": "auto",
  "intensity": 80,
  "denoise": true
}

// layer 工具
{
  "fileId": "file_333",
  "mode": "auto",
  "smooth": true,
  "format": "png"
}
```

**output_result 示例**：

```json
// enhance 工具（单文件输出）
{
  "type": "single_file",
  "fileId": "file_result_123",
  "fileUrl": "https://cdn.example.com/result.jpg",
  "width": 2048,
  "height": 1536,
  "fileSize": 524288
}

// super-resolution 工具（多文件输出）
{
  "type": "multi_file",
  "files": [
    {
      "fileId": "file_result_111",
      "fileUrl": "https://cdn.example.com/result1.jpg",
      "originalFileId": "file_111"
    },
    {
      "fileId": "file_result_222",
      "fileUrl": "https://cdn.example.com/result2.jpg",
      "originalFileId": "file_222"
    }
  ]
}

// layer 工具（分层结果）
{
  "type": "layer",
  "layers": [
    {
      "layerType": "foreground",
      "fileId": "file_foreground_123",
      "fileUrl": "https://cdn.example.com/foreground.png"
    },
    {
      "layerType": "background",
      "fileId": "file_background_123",
      "fileUrl": "https://cdn.example.com/background.png"
    }
  ]
}
```

---

## 🔍 查询示例

### 1. 获取用户的历史记录列表

```sql
SELECT 
  h.id,
  h.tool_id,
  t.name AS tool_name,
  h.status,
  h.input_file_count,
  h.output_file_count,
  h.processing_time,
  h.created_at,
  -- 从 JSON 中提取常用字段用于显示
  JSON_EXTRACT(h.input_params, '$.fileId') AS input_file_id,
  JSON_EXTRACT(h.output_result, '$.fileId') AS output_file_id
FROM tool_history h
LEFT JOIN tools t ON h.tool_id = t.id
WHERE h.user_id = ?
ORDER BY h.created_at DESC
LIMIT ? OFFSET ?;
```

### 2. 获取历史记录详情

```sql
SELECT 
  h.*,
  t.name AS tool_name,
  t.description AS tool_description
FROM tool_history h
LEFT JOIN tools t ON h.tool_id = t.id
WHERE h.id = ? AND h.user_id = ?;
```

### 3. 按工具类型统计

```sql
SELECT 
  t.name,
  COUNT(*) AS total_count,
  SUM(CASE WHEN h.status = 1 THEN 1 ELSE 0 END) AS success_count,
  AVG(h.processing_time) AS avg_processing_time
FROM tool_history h
LEFT JOIN tools t ON h.tool_id = t.id
WHERE h.user_id = ?
GROUP BY h.tool_id;
```

---

## 📝 API 设计建议

### 1. 创建历史记录

```javascript
POST /api/tool/history
{
  "toolId": "enhance",
  "inputParams": {
    "fileId": "file_123",
    "scale": "2",
    "format": "original",
    "quality": 90
  }
}

// 返回
{
  "code": 0,
  "data": {
    "historyId": 123,
    "taskId": "task_456"
  }
}
```

### 2. 更新历史记录（任务完成时）

```javascript
PUT /api/tool/history/:id
{
  "status": 1, // 1-成功，2-失败
  "outputResult": {
    "type": "single_file",
    "fileId": "file_result_123",
    "fileUrl": "https://..."
  },
  "processingTime": 15
}
```

### 3. 获取历史记录列表

```javascript
GET /api/tool/history?page=1&pageSize=20&toolId=enhance

// 返回
{
  "code": 0,
  "data": {
    "list": [...],
    "total": 100,
    "page": 1,
    "pageSize": 20
  }
}
```

### 4. 获取历史记录详情

```javascript
GET /api/tool/history/:id

// 返回完整的历史记录，包括 inputParams 和 outputResult
```

---

## 🎯 方案二：键值对表方案（备选）

如果对查询性能要求很高，可以考虑使用键值对表：

```sql
-- 工具历史记录主表
CREATE TABLE `tool_history` (
  `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
  `user_id` BIGINT NOT NULL,
  `tool_id` VARCHAR(50) NOT NULL,
  `status` TINYINT DEFAULT 0,
  `created_at` DATETIME DEFAULT CURRENT_TIMESTAMP,
  ...
);

-- 工具历史参数表
CREATE TABLE `tool_history_params` (
  `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
  `history_id` BIGINT NOT NULL,
  `param_key` VARCHAR(100) NOT NULL,
  `param_value` TEXT,
  `param_type` VARCHAR(20) COMMENT 'string, number, boolean, json',
  INDEX `idx_history_id` (`history_id`),
  INDEX `idx_key` (`param_key`)
);

-- 工具历史结果表
CREATE TABLE `tool_history_results` (
  `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
  `history_id` BIGINT NOT NULL,
  `result_key` VARCHAR(100) NOT NULL,
  `result_value` TEXT,
  `result_type` VARCHAR(20),
  INDEX `idx_history_id` (`history_id`)
);
```

**优点**：
- 查询性能好，可以针对特定参数建立索引
- 数据验证可以在数据库层完成

**缺点**：
- 表结构复杂，需要多表关联
- 开发复杂度高
- 扩展性相对较差

---

## 💡 推荐方案

**推荐使用方案一（JSON 存储方案）**，原因：

1. **灵活性高**：不同工具的参数差异大，JSON 可以灵活存储
2. **开发效率高**：实现简单，不需要复杂的表关联
3. **性能足够**：对于历史记录查询场景，JSON 查询性能完全够用
4. **易于扩展**：新增工具或参数时，不需要修改表结构
5. **MySQL 5.7+ 支持**：JSON 字段有良好的索引和查询支持

---

## 🔧 实现建议

### 1. 后端实现

```javascript
// 创建历史记录
async function createToolHistory(userId, toolId, inputParams) {
  const inputFileCount = calculateFileCount(inputParams);
  
  const [result] = await db.query(`
    INSERT INTO tool_history 
    (user_id, tool_id, input_params, input_file_count, status)
    VALUES (?, ?, ?, ?, 0)
  `, [userId, toolId, JSON.stringify(inputParams), inputFileCount]);
  
  return result.insertId;
}

// 更新历史记录（任务完成）
async function updateToolHistory(historyId, status, outputResult, processingTime) {
  const outputFileCount = calculateFileCount(outputResult);
  
  await db.query(`
    UPDATE tool_history 
    SET status = ?, 
        output_result = ?,
        output_file_count = ?,
        processing_time = ?,
        updated_at = NOW()
    WHERE id = ?
  `, [status, JSON.stringify(outputResult), outputFileCount, processingTime, historyId]);
}

// 获取历史记录列表
async function getToolHistoryList(userId, { page = 1, pageSize = 20, toolId }) {
  const offset = (page - 1) * pageSize;
  const whereClause = toolId ? 'AND h.tool_id = ?' : '';
  const params = toolId ? [userId, toolId, pageSize, offset] : [userId, pageSize, offset];
  
  const [list] = await db.query(`
    SELECT 
      h.id,
      h.tool_id,
      t.name AS tool_name,
      h.status,
      h.input_file_count,
      h.output_file_count,
      h.processing_time,
      h.created_at,
      JSON_EXTRACT(h.input_params, '$.fileId') AS input_file_id,
      JSON_EXTRACT(h.output_result, '$.fileId') AS output_file_id
    FROM tool_history h
    LEFT JOIN tools t ON h.tool_id = t.id
    WHERE h.user_id = ? ${whereClause}
    ORDER BY h.created_at DESC
    LIMIT ? OFFSET ?
  `, params);
  
  return list;
}
```

### 2. 前端实现

```javascript
// 提交工具任务时，创建历史记录
const handleSubmit = async (values) => {
  // 1. 创建历史记录
  const historyRes = await createToolHistory({
    toolId: tool.id,
    inputParams: values
  });
  
  // 2. 提交任务
  const taskRes = await useTool({
    toolId: tool.id,
    ...values,
    historyId: historyRes.data.historyId
  });
  
  // 3. 轮询任务状态
  // 任务完成时，更新历史记录
  await updateToolHistory(historyRes.data.historyId, {
    status: 1,
    outputResult: taskResult,
    processingTime: elapsedTime
  });
};
```

---

## 📊 数据统计示例

```sql
-- 用户使用最多的工具
SELECT 
  t.name,
  COUNT(*) AS usage_count
FROM tool_history h
LEFT JOIN tools t ON h.tool_id = t.id
WHERE h.user_id = ?
GROUP BY h.tool_id
ORDER BY usage_count DESC;

-- 最近7天的使用趋势
SELECT 
  DATE(created_at) AS date,
  COUNT(*) AS count
FROM tool_history
WHERE user_id = ? 
  AND created_at >= DATE_SUB(NOW(), INTERVAL 7 DAY)
GROUP BY DATE(created_at)
ORDER BY date;
```

---

## 🎨 前端历史记录页面设计建议

### 列表页 (`/history`)

```javascript
// 显示字段：
- 工具名称
- 输入文件缩略图
- 输出文件缩略图（如果成功）
- 状态（处理中/成功/失败）
- 创建时间
- 操作（查看详情/删除）
```

### 详情页 (`/history/:id`)

```javascript
// 显示内容：
- 工具信息
- 输入参数（格式化显示）
- 输出结果（图片预览/下载）
- 处理耗时
- 创建时间
```

---

## ✅ 总结

1. **使用 JSON 存储方案**，灵活且易于扩展
2. **建立必要的索引**，优化查询性能
3. **分离文件管理**，使用 `tool_history_files` 表管理文件关联
4. **设计清晰的 API**，便于前端调用
5. **考虑数据清理**，定期清理过期的历史记录

