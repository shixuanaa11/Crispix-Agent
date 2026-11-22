# 工具接口 API 文档

## 📋 目录

- [概述](#概述)
- [基础信息](#基础信息)
- [工具列表](#工具列表)
- [接口详情](#接口详情)
- [状态码说明](#状态码说明)
- [错误处理](#错误处理)
- [使用示例](#使用示例)
- [注意事项](#注意事项)

---

## 概述

工具接口提供图像处理、增强、编辑等功能，采用**异步执行模式**。客户端提交任务后立即返回任务ID，然后通过轮询查询接口获取任务状态和结果。

### 执行流程

```
1. 客户端调用执行接口 → 立即返回 taskId 和 pending 状态
2. 客户端轮询查询接口 → 获取任务状态（pending/success/failed）
3. 任务完成后 → 返回结果（包含 fileIds 和 urls）
```

---

## 基础信息

### Base URL

```
开发环境: http://localhost:8080
生产环境: https://your-domain.com
```

### 认证方式

- **大部分接口**：需要在请求头中携带登录 Token（由 `@RequireMember` 注解控制）
- **测试接口**：`/tool/recraft-crisp-upscale` 和 `/tool/qwen-image-layered` 目前不校验登录（测试阶段）

### 请求格式

- Content-Type: `application/json`
- 请求体：JSON 格式

### 响应格式

所有接口统一返回 `BaseResponse<T>` 格式：

```json
{
  "code": 0,           // 0表示成功，非0表示失败
  "message": "success", // 响应消息
  "data": {            // 响应数据（泛型）
    // 具体数据内容
  }
}
```

---

## 工具列表

| 工具ID | 工具名称 | 分类 | 描述 |
|--------|---------|------|------|
| `recraft-crisp-upscale` | 图像超分增强 | enhance | 图像清晰度增强工具 |
| `clarity-upscaler` | 超清实感 | enhance | 图像超清实感增强工具 |
| `qwen-image-layered` | 图像分层 | process | 智能图像分层工具 |
| `flux-kontext-pro` | 智能改图 | edit | 基于AI的智能图像编辑工具 |

---

## 接口详情

### 1. 执行 Recraft Crisp Upscale（图像超分增强）

**接口地址：** `POST /tool/recraft-crisp-upscale`

**认证：** 无需登录（测试阶段）

**限流：** 无

**请求参数：**

```json
{
  "image": "file_abc123"  // 图片fileId（必填）
}
```

**响应示例：**

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "taskId": "550e8400-e29b-41d4-a716-446655440000",
    "toolId": "recraft-crisp-upscale",
    "status": "pending",
    "message": "工具调用已提交，正在处理中"
  }
}
```

**说明：**
- 接口立即返回，不等待任务完成
- 使用返回的 `taskId` 查询任务状态

---

### 2. 执行 Clarity Upscaler（超清实感）

**接口地址：** `POST /tool/clarity-upscaler`

**认证：** 需要登录（`@RequireMember`）

**限流：** 每用户每分钟最多 20 次

**请求参数：**

```json
{
  "image": "file_abc123",  // 图片fileId（必填）
  "scale": 2                // 放大倍数（可选，默认2）
}
```

**响应示例：**

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "taskId": "550e8400-e29b-41d4-a716-446655440000",
    "toolId": "clarity-upscaler",
    "status": "pending",
    "message": "工具调用已提交，正在处理中"
  }
}
```

---

### 3. 执行 Qwen Image Layered（图像分层）

**接口地址：** `POST /tool/qwen-image-layered`

**认证：** 无需登录（测试阶段）

**限流：** 无（测试阶段）

**请求参数：**

```json
{
  "image": "file_abc123",        // 图片fileId（必填）
  "numLayers": 3,                // 解析的图层数（可选）
  "description": "auto",         // 描述（可选，默认"auto"）
  "outputFormat": "webp",        // 输出格式（可选，如"webp"）
  "outputQuality": 100           // 输出质量（可选，默认100）
}
```

**响应示例：**

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "taskId": "550e8400-e29b-41d4-a716-446655440000",
    "toolId": "qwen-image-layered",
    "status": "pending",
    "message": "工具调用已提交，正在处理中"
  }
}
```

---

### 4. 查询工具执行状态

**接口地址：** `GET /tool/status/{taskId}`

**认证：** 无需登录

**限流：** 每IP每分钟最多 100 次

**路径参数：**

- `taskId`：任务ID（从执行接口返回）

**响应示例（处理中）：**

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "taskId": "550e8400-e29b-41d4-a716-446655440000",
    "toolId": "recraft-crisp-upscale",
    "toolName": "图像超分增强",
    "status": "pending",
    "errorMessage": null,
    "inputParams": {
      "image": "file_abc123",
      "imageUrl": "https://cos.crispix.fun/path/to/image.jpg"
    },
    "outputResult": null,
    "processingTime": null,
    "createdAt": "2026-01-24T10:00:00",
    "updatedAt": "2026-01-24T10:00:00"
  }
}
```

**响应示例（成功）：**

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "taskId": "550e8400-e29b-41d4-a716-446655440000",
    "toolId": "recraft-crisp-upscale",
    "toolName": "图像超分增强",
    "status": "success",
    "errorMessage": null,
    "inputParams": {
      "image": "file_abc123",
      "imageUrl": "https://cos.crispix.fun/path/to/image.jpg"
    },
    "outputResult": {
      "fileIds": ["file_xyz789", "file_def456"],
      "urls": [
        "https://cos.crispix.fun/path/to/output1.jpg",
        "https://cos.crispix.fun/path/to/output2.jpg"
      ],
      "fileCount": 2
    },
    "processingTime": 45,
    "createdAt": "2026-01-24T10:00:00",
    "updatedAt": "2026-01-24T10:00:15"
  }
}
```

**响应示例（失败）：**

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "taskId": "550e8400-e29b-41d4-a716-446655440000",
    "toolId": "recraft-crisp-upscale",
    "toolName": "图像超分增强",
    "status": "failed",
    "errorMessage": "系统繁忙，请稍后重试",
    "inputParams": {
      "image": "file_abc123",
      "imageUrl": "https://cos.crispix.fun/path/to/image.jpg"
    },
    "outputResult": null,
    "processingTime": 0,
    "createdAt": "2026-01-24T10:00:00",
    "updatedAt": "2026-01-24T10:00:01"
  }
}
```

**说明：**
- 使用 Redis 缓存，已完成任务缓存 5 分钟，处理中任务缓存 30 秒
- `inputParams.imageUrl` 和 `outputResult.urls` 是自动从 fileId 转换的，可直接用于前端显示

---

### 5. 查询使用记录（可选）

**接口地址：** `GET /tool/usage/records`

**认证：** 需要登录

**限流：** 无

**查询参数：**

- `pageNum`：页码（默认1）
- `pageSize`：每页数量（默认10）
- `toolId`：工具ID（可选，筛选特定工具）
- `startTime`：开始时间（可选）
- `endTime`：结束时间（可选）

**响应示例：**

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "records": [
      {
        "id": 1,
        "toolId": "recraft-crisp-upscale",
        "toolName": "图像超分增强",
        "status": "success",
        "createdAt": "2026-01-24T10:00:00"
      }
    ],
    "total": 100,
    "pageNum": 1,
    "pageSize": 10
  }
}
```

---

### 6. 查询使用统计（可选）

**接口地址：** `GET /tool/usage/statistics`

**认证：** 需要登录

**限流：** 无

**查询参数：**

- `startTime`：开始时间（可选）
- `endTime`：结束时间（可选）
- `toolId`：工具ID（可选）

**响应示例：**

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "totalCount": 150,
    "successCount": 140,
    "failedCount": 10,
    "toolStatistics": [
      {
        "toolId": "recraft-crisp-upscale",
        "toolName": "图像超分增强",
        "count": 80,
        "successCount": 75,
        "failedCount": 5
      }
    ]
  }
}
```

---

## 状态码说明

### 任务状态（status）

| 状态值 | 说明 | 描述 |
|--------|------|------|
| `pending` | 处理中 | 任务已提交，正在后台执行 |
| `success` | 成功 | 任务执行成功，可以获取结果 |
| `failed` | 失败 | 任务执行失败，查看 errorMessage |

### HTTP 状态码

| 状态码 | 说明 |
|--------|------|
| 200 | 请求成功 |
| 400 | 请求参数错误 |
| 401 | 未登录或登录已过期 |
| 403 | 无权限访问（非会员） |
| 429 | 请求过于频繁（触发限流） |
| 500 | 服务器内部错误 |

### 业务错误码（BaseResponse.code）

| 错误码 | 说明 |
|--------|------|
| 0 | 成功 |
| 40000 | 请求参数错误 |
| 40001 | 请求数据为空 |
| 40100 | 未登录 |
| 40101 | 无权限访问 |
| 40102 | 非会员（需要会员权限） |
| 42900 | 请求过于频繁 |
| 50000 | 系统内部异常 |
| 50001 | 操作失败 |

---

## 错误处理

### 常见错误场景

#### 1. 线程池队列已满

**触发条件：** 系统并发任务超过 1000 个

**响应：**

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "taskId": "xxx",
    "toolId": "recraft-crisp-upscale",
    "status": "failed",
    "message": "系统繁忙，请稍后重试"
  }
}
```

**处理建议：** 提示用户稍后重试，或实现重试机制

#### 2. 限流触发

**响应：**

```json
{
  "code": 42900,
  "message": "工具调用过于频繁，请稍后再试",
  "data": null
}
```

**处理建议：** 提示用户等待后重试

#### 3. 图片不存在

**响应：**

```json
{
  "code": 40000,
  "message": "图片不存在: file_xxx",
  "data": null
}
```

**处理建议：** 检查 fileId 是否正确，或重新上传图片

#### 4. 任务不存在

**响应：**

```json
{
  "code": 40000,
  "message": "任务不存在",
  "data": null
}
```

**处理建议：** 检查 taskId 是否正确

---

## 使用示例

### JavaScript/TypeScript 示例

```typescript
// 1. 执行工具
async function executeTool(imageFileId: string) {
  const response = await fetch('/tool/recraft-crisp-upscale', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      // 'Authorization': 'Bearer ' + token  // 测试接口不需要
    },
    body: JSON.stringify({
      image: imageFileId
    })
  });
  
  const result = await response.json();
  if (result.code === 0) {
    return result.data.taskId;
  } else {
    throw new Error(result.message);
  }
}

// 2. 轮询查询状态
async function pollTaskStatus(taskId: string): Promise<any> {
  const maxAttempts = 60; // 最多轮询60次
  const interval = 2000; // 每2秒查询一次
  
  for (let i = 0; i < maxAttempts; i++) {
    const response = await fetch(`/tool/status/${taskId}`);
    const result = await response.json();
    
    if (result.code === 0) {
      const status = result.data.status;
      
      if (status === 'success') {
        return result.data; // 返回完整结果
      } else if (status === 'failed') {
        throw new Error(result.data.errorMessage || '任务执行失败');
      }
      // status === 'pending'，继续轮询
    } else {
      throw new Error(result.message);
    }
    
    // 等待后继续轮询
    await new Promise(resolve => setTimeout(resolve, interval));
  }
  
  throw new Error('任务执行超时');
}

// 3. 完整使用流程
async function useTool(imageFileId: string) {
  try {
    // 提交任务
    const taskId = await executeTool(imageFileId);
    console.log('任务已提交，taskId:', taskId);
    
    // 轮询查询状态
    const result = await pollTaskStatus(taskId);
    console.log('任务完成，结果:', result);
    
    // 获取输出图片URL
    if (result.outputResult && result.outputResult.urls) {
      result.outputResult.urls.forEach((url: string, index: number) => {
        console.log(`输出图片 ${index + 1}:`, url);
      });
    }
    
    return result;
  } catch (error) {
    console.error('工具执行失败:', error);
    throw error;
  }
}
```

### React Hook 示例

```typescript
import { useState, useEffect } from 'react';

interface ToolStatus {
  status: 'pending' | 'success' | 'failed';
  outputResult?: {
    fileIds: string[];
    urls: string[];
    fileCount: number;
  };
  errorMessage?: string;
}

function useToolExecution(imageFileId: string | null) {
  const [taskId, setTaskId] = useState<string | null>(null);
  const [status, setStatus] = useState<ToolStatus | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // 提交任务
  const executeTool = async () => {
    if (!imageFileId) return;
    
    setLoading(true);
    setError(null);
    
    try {
      const response = await fetch('/tool/recraft-crisp-upscale', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ image: imageFileId })
      });
      
      const result = await response.json();
      if (result.code === 0) {
        setTaskId(result.data.taskId);
        setStatus({ status: 'pending' });
      } else {
        throw new Error(result.message);
      }
    } catch (err: any) {
      setError(err.message);
    } finally {
      setLoading(false);
    }
  };

  // 轮询查询状态
  useEffect(() => {
    if (!taskId) return;
    
    const pollInterval = setInterval(async () => {
      try {
        const response = await fetch(`/tool/status/${taskId}`);
        const result = await response.json();
        
        if (result.code === 0) {
          const currentStatus = result.data.status;
          setStatus({
            status: currentStatus,
            outputResult: result.data.outputResult,
            errorMessage: result.data.errorMessage
          });
          
          // 如果任务完成（成功或失败），停止轮询
          if (currentStatus === 'success' || currentStatus === 'failed') {
            clearInterval(pollInterval);
          }
        }
      } catch (err: any) {
        setError(err.message);
        clearInterval(pollInterval);
      }
    }, 2000); // 每2秒查询一次
    
    return () => clearInterval(pollInterval);
  }, [taskId]);

  return {
    executeTool,
    taskId,
    status,
    loading,
    error
  };
}

// 使用示例
function ToolComponent() {
  const { executeTool, status, loading, error } = useToolExecution('file_abc123');
  
  return (
    <div>
      <button onClick={executeTool} disabled={loading}>
        {loading ? '提交中...' : '执行工具'}
      </button>
      
      {status?.status === 'pending' && <p>处理中...</p>}
      {status?.status === 'success' && (
        <div>
          <p>执行成功！</p>
          {status.outputResult?.urls.map((url, index) => (
            <img key={index} src={url} alt={`输出 ${index + 1}`} />
          ))}
          )}
        </div>
      )}
      {status?.status === 'failed' && (
        <p>执行失败: {status.errorMessage}</p>
      )}
      {error && <p>错误: {error}</p>}
    </div>
  );
}
```

---

## 注意事项

### 1. 文件ID格式

- 所有图片参数使用 `fileId` 格式，如：`file_abc123`
- `fileId` 通过图片上传接口获取
- 不要直接使用图片URL作为参数

### 2. 异步执行模式

- 执行接口**立即返回**，不等待任务完成
- 必须通过轮询查询接口获取任务状态和结果
- 建议轮询间隔：2-3 秒
- 建议最大轮询次数：60 次（约 2-3 分钟）

### 3. 状态查询优化

- 查询接口使用 Redis 缓存
- 已完成任务缓存 5 分钟
- 处理中任务缓存 30 秒
- 可以适当提高轮询频率，不会对服务器造成过大压力

### 4. 限流说明

- **执行接口**：每用户每分钟最多 20 次
- **查询接口**：每IP每分钟最多 100 次
- 触发限流时返回 429 状态码，需要等待后重试

### 5. 错误处理建议

- 实现重试机制（特别是网络错误）
- 对于 "系统繁忙" 错误，建议延迟重试（如 5 秒后）
- 对于限流错误，建议指数退避重试

### 6. 图片URL使用

- 响应中的 `urls` 数组可以直接用于前端显示
- `fileIds` 用于后端存储和关联
- 图片URL有时效性，建议及时使用

### 7. 测试接口说明

- `/tool/recraft-crisp-upscale` 和 `/tool/qwen-image-layered` 目前为测试接口
- 测试接口不校验登录，使用固定用户ID
- **生产环境需要恢复登录校验**

### 8. 并发限制

- 系统最多同时处理 1000 个任务
- 超过限制时，新任务会立即返回失败（status: "failed", message: "系统繁忙，请稍后重试"）
- 建议前端实现队列机制，避免同时提交过多任务

---

## 更新日志

### 2026-01-24

- 初始版本
- 支持 3 个工具接口（recraft-crisp-upscale, clarity-upscaler, qwen-image-layered）
- 实现异步执行和状态查询
- 添加线程池队列满时的错误处理
- 状态值改为字符串格式（pending/success/failed）

---

## 联系方式

如有问题或建议，请联系后端开发团队。
