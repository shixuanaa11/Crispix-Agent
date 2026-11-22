# Sandbox Gateway 技术文档

> 基于 E2B SDK 的沙箱代理服务，为 Java Agent 后端提供 Bash 执行和文件系统操作能力。

---

## 目录

- [1. 架构概览](#1-架构概览)
- [2. E2B SDK 能力清单](#2-e2b-sdk-能力清单)
- [3. 沙箱生命周期管理](#3-沙箱生命周期管理)
- [4. API 接口契约](#4-api-接口契约)
- [5. 环境变量配置](#5-环境变量配置)
- [6. 业务代码实现清单](#6-业务代码实现清单)
- [7. 调用方（Java）集成指南](#7-调用方java-集成指南)
- [8. 部署与启动](#8-部署与启动)

---

## 1. 架构概览

```
┌──────────────┐     HTTP/JSON      ┌──────────────────┐     E2B SDK      ┌──────────────────┐
│  Java Agent  │ ──────────────────> │  Sandbox Gateway  │ ──────────────> │  E2B Cloud       │
│  (OkHttp)    │ <────────────────── │  (FastAPI)        │ <────────────── │  Sandbox (Linux) │
└──────────────┘                    └──────────────────┘                 └──────────────────┘
```

- **Java Agent**：通过 `OkHttpClient` 发送 JSON 请求到 Gateway
- **Sandbox Gateway**：FastAPI 服务，管理 E2B 沙箱实例，暴露 REST API
- **E2B Cloud Sandbox**：云端隔离 Linux 虚拟机，运行 Bash 和文件操作

**核心设计原则**：

- 每个 `session_id` 对应一个沙箱实例，session 级别复用
- 沙箱超时后自动暂停（pause）而非销毁（kill），保留文件系统状态
- 有新的请求时自动恢复（auto_resume）沙箱
- 超过 30 分钟无活动后清理沙箱

---

## 2. E2B SDK 能力清单

### 2.1 沙箱生命周期

| 参数 | 默认值 | 说明 |
|------|--------|------|
| `timeout` | 300 秒 | 沙箱存活时间。Pro 用户最长 86400 秒（24h），Hobby 用户最长 3600 秒（1h） |
| `on_timeout` | `"kill"` | `"kill"` 销毁 / `"pause"` 暂停（保留完整状态） |
| `auto_resume` | `false` | `true` 时，暂停的沙箱收到请求自动恢复 |
| `set_timeout(sec)` | — | 运行时动态延长沙箱超时 |

**暂停的沙箱永久保留**，不会自动删除。只有显式调用 `sandbox.kill()` 才会销毁。

### 2.2 命令执行

| 方法 | 说明 |
|------|------|
| `sandbox.commands.run(cmd, timeout)` | 执行 Bash 命令，返回 `exit_code`、`stdout`、`stderr` |

### 2.3 文件系统操作

| 方法 | 签名 | 说明 |
|------|------|------|
| `files.read(path)` | `(path: str) -> str` | 读取文件内容，返回字符串 |
| `files.write(path, data)` | `(path: str, data: str) -> WriteInfo` | 写入文件，**自动创建父目录**，存在则覆盖 |
| `files.write_files(files)` | `(files: List[WriteEntry]) -> List[WriteInfo]` | 批量写入文件，**不自动创建父目录** |
| `files.list(path, depth)` | `(path: str, depth: int = 1) -> List[EntryInfo]` | 列出目录内容，`EntryInfo` 含 `name`、`type`、`path` |
| `files.exists(path)` | `(path: str) -> bool` | 检查文件/目录是否存在 |
| `files.get_info(path)` | `(path: str) -> EntryInfo` | 获取文件元数据（大小、类型、权限等） |
| `files.remove(path)` | `(path: str) -> None` | 删除文件或目录 |
| `files.rename(old, new)` | `(old: str, new: str) -> EntryInfo` | 重命名/移动文件 |
| `files.make_dir(path)` | `(path: str) -> bool` | 递归创建目录 |
| `files.download_url(path)` | `(path: str) -> str` | 生成预签名下载 URL |

> **重要**：`files.write()` 写入单个文件时会**自动创建父目录**，无需手动 `mkdir -p`。
> `files.write_files()` 批量写入时**不会**自动创建父目录，需提前 `make_dir()`。

---

## 3. 沙箱生命周期管理

### 3.1 状态转换

```
         create()
    ┌──────────────┐
    │              v
    │     ┌──────────────┐     timeout + on_timeout="pause"
    │     │   RUNNING    │ ─────────────────────────────────> ┌──────────────┐
    │     └──────────────┘                                    │   PAUSED     │
    │            │  set_timeout() 续期                         └──────┬───────┘
    │            │                                                    │
    │            │ kill()                                  auto_resume │ (收到请求)
    │            v                                                    v
    │     ┌──────────────┐                                    ┌──────────────┐
    │     │  DESTROYED   │                                    │   RESUMING   │
    │     └──────────────┘                                    └──────┬───────┘
    │                                                               │
    │                                                               v
    │                                                        ┌──────────────┐
    └──────────────── 新请求时重新 create ───────────────────> │   RUNNING    │
                                                             └──────────────┘
```

### 3.2 实现模式

```python
def get_or_create_sandbox(session_id: str) -> Sandbox:
    if session_id in _sandbox_cache:
        sandbox = _sandbox_cache[session_id]
        try:
            # 每次活动续期，防止沙箱超时
            sandbox.set_timeout(SANDBOX_TIMEOUT)
            _last_activity[session_id] = time.time()
            return sandbox
        except Exception:
            # 沙箱可能已被暂停或销毁，重新创建
            _sandbox_cache.pop(session_id, None)

    sandbox = Sandbox.create(
        template=SANDBOX_TEMPLATE,
        timeout=SANDBOX_TIMEOUT,
        api_key=E2B_API_KEY,
        lifecycle={
            "on_timeout": "pause",   # 超时暂停而非销毁
            "auto_resume": True,     # 有请求时自动恢复
        },
    )
    _sandbox_cache[session_id] = sandbox
    _last_activity[session_id] = time.time()
    return sandbox
```

---

## 4. API 接口契约

> **Base URL**：`http://127.0.0.1:1602`
> **Content-Type**：`application/json; charset=utf-8`

### 4.1 健康检查

```
GET /health
```

**响应**：

```json
{
  "status": "ok",
  "cached_sessions": 3
}
```

---

### 4.2 Bash 命令执行

```
POST /v1/sandbox/bash/exec
```

**请求体**：

```json
{
  "session_id": "req-abc-123",
  "command": "python3 -c \"print('hello world')\""
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `session_id` | string | 是 | 会话 ID，关联沙箱实例 |
| `command` | string | 是 | 要执行的 Bash 命令，支持多行 |

**响应**：

```json
{
  "exit_code": 0,
  "stdout": "hello world\n",
  "stderr": ""
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `exit_code` | int | 命令退出码，0 表示成功 |
| `stdout` | string | 标准输出 |
| `stderr` | string | 标准错误输出 |

**错误响应**（HTTP 500）：

```json
{
  "detail": "Sandbox not found for session: req-abc-123"
}
```

---

### 4.3 读取文件

```
POST /v1/sandbox/file/read
```

**请求体**：

```json
{
  "session_id": "req-abc-123",
  "file_path": "/home/user/workspace/script.py"
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `session_id` | string | 是 | 会话 ID |
| `file_path` | string | 是 | 沙箱中的文件绝对路径 |

**成功响应**：

```json
{
  "success": true,
  "content": "print('hello world')\n",
  "file_path": "/home/user/workspace/script.py"
}
```

**文件不存在**：

```json
{
  "success": false,
  "error": "文件不存在: /home/user/workspace/script.py"
}
```

---

### 4.4 写入文件

```
POST /v1/sandbox/file/write
```

**请求体**：

```json
{
  "session_id": "req-abc-123",
  "file_path": "/home/user/workspace/report.html",
  "content": "<html><body><h1>Report</h1></body></html>"
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `session_id` | string | 是 | 会话 ID |
| `file_path` | string | 是 | 目标文件绝对路径，父目录不存在时自动创建 |
| `content` | string | 是 | 文件内容 |

**成功响应**：

```json
{
  "success": true,
  "file_path": "/home/user/workspace/report.html"
}
```

**失败响应**：

```json
{
  "success": false,
  "error": "写入失败原因..."
}
```

---

### 4.5 编辑文件（字符串替换）

```
POST /v1/sandbox/file/edit
```

**请求体**：

```json
{
  "session_id": "req-abc-123",
  "file_path": "/home/user/workspace/script.py",
  "old_string": "print('hello')",
  "new_string": "print('hello world')"
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `session_id` | string | 是 | 会话 ID |
| `file_path` | string | 是 | 要编辑的文件路径 |
| `old_string` | string | 是 | 需替换的原始文本，必须与文件内容**完全匹配**（含空格缩进） |
| `new_string` | string | 是 | 替换后的新文本 |

**成功响应**：

```json
{
  "success": true,
  "file_path": "/home/user/workspace/script.py"
}
```

**匹配失败**：

```json
{
  "success": false,
  "error": "未找到匹配的文本: print('hello')..."
}
```

**多处匹配**：

```json
{
  "success": false,
  "error": "找到 3 处匹配，请提供更精确的上下文使匹配唯一"
}
```

---

### 4.6 列出目录文件 ⚠️ 待实现

```
POST /v1/sandbox/file/list
```

**请求体**：

```json
{
  "session_id": "req-abc-123",
  "dir_path": "/home/user/workspace",
  "depth": 1
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `session_id` | string | 是 | 会话 ID |
| `dir_path` | string | 否 | 目录路径，默认 `/home/user` |
| `depth` | int | 否 | 递归深度，默认 1 |

**成功响应**：

```json
{
  "success": true,
  "files": [
    {
      "name": "script.py",
      "type": "file",
      "path": "/home/user/workspace/script.py"
    },
    {
      "name": "report.html",
      "type": "file",
      "path": "/home/user/workspace/report.html"
    },
    {
      "name": "data",
      "type": "directory",
      "path": "/home/user/workspace/data"
    }
  ]
}
```

---

### 4.7 删除文件 ⚠️ 可选扩展

```
POST /v1/sandbox/file/remove
```

**请求体**：

```json
{
  "session_id": "req-abc-123",
  "file_path": "/home/user/workspace/temp.txt"
}
```

**成功响应**：

```json
{
  "success": true,
  "file_path": "/home/user/workspace/temp.txt"
}
```

---

### 4.8 生成下载链接 ⚠️ 可选扩展

```
POST /v1/sandbox/file/download-url
```

**请求体**：

```json
{
  "session_id": "req-abc-123",
  "file_path": "/home/user/workspace/report.html"
}
```

**成功响应**：

```json
{
  "success": true,
  "url": "https://sandbox.e2b.app/files/xxx?signature=yyy",
  "file_path": "/home/user/workspace/report.html"
}
```

---

## 5. 环境变量配置

| 变量 | 默认值 | 说明 |
|------|--------|------|
| `E2B_API_KEY` | (必填) | E2B API Key，从 [E2B Dashboard](https://e2b.dev/dashboard) 获取 |
| `SANDBOX_TEMPLATE` | `base` | 沙箱模板，默认 `base`（含 Python3、Node.js、常用工具） |
| `SANDBOX_TIMEOUT` | `300` | 沙箱超时秒数，默认 5 分钟。Pro 用户最长 86400 |
| `CLEANUP_AFTER_SECONDS` | `1800` | 无活动后清理秒数，默认 30 分钟 |
| `HOST` | `0.0.0.0` | 服务监听地址 |
| `PORT` | `1602` | 服务监听端口 |

**`.env` 文件示例**：

```env
E2B_API_KEY=e2b_your_api_key_here
SANDBOX_TEMPLATE=base
SANDBOX_TIMEOUT=600
CLEANUP_AFTER_SECONDS=1800
HOST=0.0.0.0
PORT=1602
```

---

## 6. 业务代码实现清单

### 6.1 必须修改（`main.py`）

| 文件 | 位置 | 改动内容 |
|------|------|----------|
| `main.py` → `get_or_create_sandbox()` | 第 88-92 行 | `Sandbox.create()` 添加 `lifecycle={"on_timeout": "pause", "auto_resume": True}` |
| `main.py` → `get_or_create_sandbox()` | 第 78-80 行 | 存活检查后调用 `sandbox.set_timeout(SANDBOX_TIMEOUT)` 续期 |
| `main.py` → `file_write()` | 第 163-166 行 | **删除** `mkdir -p` 代码块，E2B SDK 的 `files.write()` 自动创建父目录 |

### 6.2 必须新增

| 端点 | 方法 | 说明 |
|------|------|------|
| `POST /v1/sandbox/file/list` | `file_list()` | 列出目录文件，使用 `sandbox.files.list(path, depth)` |
| 请求模型 | `FileListRequest(SessionRequest)` | `dir_path` (可选) + `depth` (可选) |

### 6.3 可选扩展

| 端点 | 方法 | 说明 |
|------|------|------|
| `POST /v1/sandbox/file/remove` | `file_remove()` | 删除文件，使用 `sandbox.files.remove(path)` |
| `POST /v1/sandbox/file/download-url` | `file_download_url()` | 生成下载链接，使用 `sandbox.files.download_url(path)` |
| `POST /v1/sandbox/file/exists` | `file_exists()` | 检查文件是否存在，使用 `sandbox.files.exists(path)` |

### 6.4 关键实现代码

#### 6.4.1 沙箱创建（修改后）

```python
def get_or_create_sandbox(session_id: str) -> Sandbox:
    _cleanup_expired()

    if session_id in _sandbox_cache:
        sandbox = _sandbox_cache[session_id]
        try:
            # 每次活动续期，防止沙箱超时
            sandbox.set_timeout(SANDBOX_TIMEOUT)
            _last_activity[session_id] = time.time()
            return sandbox
        except Exception:
            logger.warning("Sandbox for session %s is dead, recreating", session_id)
            _sandbox_cache.pop(session_id, None)
            _last_activity.pop(session_id, None)

    logger.info("Creating new sandbox for session %s", session_id)
    sandbox = Sandbox.create(
        template=SANDBOX_TEMPLATE,
        timeout=SANDBOX_TIMEOUT,
        api_key=E2B_API_KEY,
        lifecycle={
            "on_timeout": "pause",   # 超时暂停，保留文件系统
            "auto_resume": True,     # 有请求时自动恢复
        },
    )
    _sandbox_cache[session_id] = sandbox
    _last_activity[session_id] = time.time()
    return sandbox
```

#### 6.4.2 文件写入（修改后）

```python
@app.post("/v1/sandbox/file/write")
async def file_write(req: FileWriteRequest):
    """在沙箱中写入文件。E2B SDK 自动创建父目录。"""
    try:
        sandbox = get_or_create_sandbox(req.session_id)
        sandbox.files.write(req.file_path, req.content)
        return {"success": True, "file_path": req.file_path}
    except Exception as e:
        logger.error("file write error for session %s: %s", req.session_id, e)
        return {"success": False, "error": str(e)}
```

#### 6.4.3 文件列表（新增）

```python
class FileListRequest(SessionRequest):
    dir_path: str = Field(default="/home/user", description="目录路径")
    depth: int = Field(default=1, ge=1, le=5, description="递归深度")

@app.post("/v1/sandbox/file/list")
async def file_list(req: FileListRequest):
    """列出沙箱中指定目录的文件。"""
    try:
        sandbox = get_or_create_sandbox(req.session_id)
        entries = sandbox.files.list(req.dir_path, depth=req.depth)
        files = [
            {"name": e.name, "type": e.type.value if hasattr(e.type, 'value') else str(e.type), "path": e.path}
            for e in entries
        ]
        return {"success": True, "files": files}
    except Exception as e:
        logger.error("file list error for session %s: %s", req.session_id, e)
        return {"success": False, "error": str(e)}
```

---

## 7. 调用方（Java）集成指南

### 7.1 现有工具与 Gateway 端点映射

| Java 工具 | Gateway 端点 | 说明 |
|-----------|-------------|------|
| `BashTool` | `POST /v1/sandbox/bash/exec` | 执行 Bash 命令 |
| `ReadFileTool` | `POST /v1/sandbox/file/read` | 读取文件内容 |
| `WriteFileTool` | `POST /v1/sandbox/file/write` | 写入文件 |
| `EditFileTool` | `POST /v1/sandbox/file/edit` | 字符串替换编辑 |
| `ListSandboxFilesTool`（待新增） | `POST /v1/sandbox/file/list` | 列出目录文件 |

### 7.2 新增 Java 工具：ListSandboxFilesTool

参照 `ReadFileTool.java` 的模式，调用 `/v1/sandbox/file/list` 端点。

**工具名**：`list_sandbox_files`

**描述**：
> 列出沙箱中指定目录的文件和子目录。帮助 Agent 了解沙箱文件系统中已有哪些文件，避免写入重名文件或读取不存在的文件。

**参数**：
- `dir_path`（string，可选）：目录路径，默认 `/home/user`
- `depth`（integer，可选）：递归深度，默认 1

### 7.3 配置项

`application.yml` 中已配置：

```yaml
autobots:
  autoagent:
    sandbox_gateway_url: "http://127.0.0.1:1602"
```

`GenieConfig.java` 中已配置：

```java
@Value("${autobots.autoagent.sandbox_gateway_url:http://127.0.0.1:1602}")
private String sandboxGatewayUrl;
```

### 7.4 工具注册

`GenieController.buildToolCollection()` 中已注册：

```java
BashTool bashTool = new BashTool();
ReadFileTool readFileTool = new ReadFileTool();
WriteFileTool writeFileTool = new WriteFileTool();
EditFileTool editFileTool = new EditFileTool();
// ListSandboxFilesTool listFilesTool = new ListSandboxFilesTool();  // 待新增
```

---

## 8. 部署与启动

### 8.1 环境要求

- Python >= 3.10
- E2B 账号及 API Key（[注册地址](https://e2b.dev)）

### 8.2 安装依赖

```bash
cd sandbox-gateway
pip install -r requirements.txt
```

### 8.3 配置环境变量

```bash
cp .env.example .env
# 编辑 .env，填入 E2B_API_KEY
```

### 8.4 启动服务

```bash
# Linux / macOS
python main.py

# Windows
start.bat
```

或使用 uvicorn 直接启动：

```bash
uvicorn main:app --host 0.0.0.0 --port 1602 --reload
```

### 8.5 验证

```bash
# 健康检查
curl http://127.0.0.1:1602/health

# 执行 Bash
curl -X POST http://127.0.0.1:1602/v1/sandbox/bash/exec \
  -H "Content-Type: application/json" \
  -d '{"session_id":"test-001","command":"echo hello && python3 --version"}'

# 写入文件
curl -X POST http://127.0.0.1:1602/v1/sandbox/file/write \
  -H "Content-Type: application/json" \
  -d '{"session_id":"test-001","file_path":"/home/user/test.txt","content":"Hello E2B"}'

# 读取文件
curl -X POST http://127.0.0.1:1602/v1/sandbox/file/read \
  -H "Content-Type: application/json" \
  -d '{"session_id":"test-001","file_path":"/home/user/test.txt"}'
```

### 8.6 API 文档

启动后访问 Swagger UI：

```
http://127.0.0.1:1602/docs
```

---

## 附录：E2B 资源链接

| 资源 | 链接 |
|------|------|
| 官方文档 | https://e2b.dev/docs |
| Python SDK 参考 | https://e2b.dev/docs/sdk-reference/python-sdk/v2.15.0/sandbox_sync |
| API 参考 | https://e2b.dev/docs/api-reference |
| 文件系统 API | https://e2b.dev/docs/filesystem/read-write |
| 沙箱持久化 | https://e2b.dev/docs/sandbox/persistence |
| 自动恢复 | https://e2b.dev/docs/sandbox/auto-resume |
| Volume（持久化存储） | https://e2b.dev/docs/volumes |
| Dashboard | https://e2b.dev/dashboard |
| GitHub | https://github.com/e2b-dev/E2B |