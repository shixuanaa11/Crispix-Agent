# AGS 沙箱 + 文件系统工具 — 可复用集成指南

> 本文档整理自 `yu-ai-code-mother` 项目的 AGS 集成方案，可直接迁移到其他 **AI 智能体 + 文件系统 Tool** 项目（Java / Python 均可）。  
> 文件 Tool 本身的语义设计见 [file-system-tools.md](./file-system-tools.md)。

---

## 1. 要解决什么问题

智能体需要读写代码文件、跑 `npm install/build`，但直接写云服务器 `tmp/` 目录存在这些问题：

| 问题 | 后果 |
|---|---|
| 无隔离 | AI 误操作可能影响宿主机 |
| 无持久化 | 重启 / 换实例后代码丢失 |
| 无法安全执行命令 | 后端进程里跑 npm 风险高 |
| 多租户混目录 | 不同会话可能互相覆盖 |

**推荐方案：沙箱执行 + 对象存储持久化**

```
┌─────────────────────────────────────────────────────────┐
│  控制面：你的后端（Spring / FastAPI / Node）              │
│    AI 调 Tool → AgsSandboxManager → Sidecar HTTP         │
├─────────────────────────────────────────────────────────┤
│  数据面：AGS 沙箱（每个 workspaceId 一个实例）            │
│    /mnt/workspace/  ← AI 读写代码                       │
│    npm / python / shell ← 在沙箱内执行                    │
├─────────────────────────────────────────────────────────┤
│  持久层：COS（通过 Tool 级挂载 + SubPath 隔离）           │
│    bucket/workspaces/{workspaceId}/...                   │
└─────────────────────────────────────────────────────────┘
```

**关键结论：**

- 后端服务**不进沙箱**，只负责调度 AI 和 Tool
- 文件读写、命令执行在**沙箱**里完成
- 数据通过 **COS 挂载**跨实例保留
- Java 项目用 **Python Sidecar + E2B SDK** 访问 AGS 数据面（官方主推路径）

---

## 2. 整体架构

> **是的，这套设计有两条路径**：由 `ags.enabled` 开关决定走「本地磁盘」还是「AGS 沙箱 + COS」。  
> Tool 和 Manager 的代码**只有一套**，切换路径对 AI 透明。

### 2.1 双路径总览

```mermaid
flowchart TB
    LLM[LLM 调用 File Tool]

    LLM --> Tools[5 个 File Tool]
    Tools --> Mgr[AgsSandboxManager<br/>统一入口，代码不变]

    Mgr --> Switch{ags.enabled?}

    Switch -->|false 本地开发| LocalPath[路径 A：本地模式]
    Switch -->|true 生产环境| SandboxPath[路径 B：沙箱模式]

    subgraph PathA["路径 A — 本地模式（ags.enabled=false）"]
        direction TB
        LocalStorage[LocalWorkspaceStorage]
        LocalDisk[("服务器本地磁盘<br/>tmp/code_output/workspaceId/")]
        LocalNpm[VueProjectBuilder<br/>本机 npm install/build]
        LocalStorage --> LocalDisk
        Mgr -.->|构建/部署| LocalNpm
        LocalNpm --> LocalDisk
    end

    subgraph PathB["路径 B — 沙箱模式（ags.enabled=true）"]
        direction TB
        AgsStorage[AgsWorkspaceStorage]
        Sidecar[Python Sidecar<br/>FastAPI]
        Sandbox[AGS Sandbox 实例<br/>/mnt/workspace/]
        COS[("COS 对象存储<br/>workspaces/workspaceId/")]
        LocalMirror[("本地镜像目录<br/>tmp/... 仅部署/下载时写入")]
        AgsStorage -->|HTTP| Sidecar
        Sidecar --> Sandbox
        Sandbox <-->|COSFS 挂载 + SubPath| COS
        AgsStorage -.->|materialize| LocalMirror
    end

    LocalPath --> LocalStorage
    SandboxPath --> AgsStorage
```

### 2.2 两条路径对比

| 维度 | 路径 A：本地模式 | 路径 B：沙箱模式 |
|---|---|---|
| 开关 | `ags.enabled=false`（默认） | `ags.enabled=true` |
| Storage 实现 | `LocalWorkspaceStorage` | `AgsWorkspaceStorage` |
| AI 读写文件 | 直接写服务器 `tmp/code_output/` | 写沙箱 `/mnt/workspace/`，同步到 COS |
| 命令执行（npm build） | 后端机器上跑 `VueProjectBuilder` | Sidecar 在沙箱内跑 `npm install/build` |
| 持久化 | 仅本地磁盘，重启/换机可能丢 | COS 持久化，跨实例保留 |
| 隔离性 | 无沙箱隔离 | 每个 workspaceId 独立 SubPath + 沙箱 |
| 部署/下载 | 直接读本地目录 | 先 **materialize** 把沙箱/COS 文件拉回本地再打包 |

### 2.3 路径 A 详图（本地开发）

```mermaid
sequenceDiagram
    participant AI as LLM / Tool
    participant Mgr as AgsSandboxManager
    participant Local as LocalWorkspaceStorage
    participant Disk as tmp/code_output/

    AI->>Mgr: readFile(id, "src/App.vue")
    Mgr->>Local: readFile(...)
    Local->>Disk: Files.readString()
    Disk-->>Local: 文件内容
    Local-->>Mgr: 字符串结果
    Mgr-->>AI: 返回给 AI

    Note over AI,Disk: 生成结束后构建
    AI->>Mgr: finishVueGeneration(id)
    Mgr->>Mgr: VueProjectBuilder.buildProject(本地路径)
    Note over Mgr,Disk: npm 在后端服务器上执行
```

### 2.4 路径 B 详图（AGS 生产）

```mermaid
sequenceDiagram
    participant AI as LLM / Tool
    participant Mgr as AgsSandboxManager
    participant Ags as AgsWorkspaceStorage
    participant SC as Python Sidecar
    participant SB as AGS Sandbox
    participant COS as COS
    participant Local as tmp/code_output/（镜像）

    AI->>Mgr: writeFile(id, "src/App.vue", content)
    Mgr->>Ags: writeFile(...)
    Ags->>SC: POST /write
    SC->>SB: sandbox.files.write(/mnt/workspace/...)
    SB->>COS: COSFS 持久化
    SC-->>Ags: success
    Ags-->>AI: "文件写入成功"

    Note over AI,Local: 生成结束 / 部署 / 下载
    Mgr->>Ags: buildProject → POST /build
    Ags->>SC: npm install && npm run build（在沙箱内）
    Mgr->>Ags: materializeToLocal(id, "dist")
    Ags->>SC: POST /materialize
    SC->>SB: find + read files
    SC-->>Ags: files[]
    Ags->>Local: 写入本地镜像目录
    Note over Local: 后续 deploy / zip 下载走本地
```

### 2.5 为什么沙箱模式还需要本地目录？

沙箱 + COS 是 **AI 工作区的真相源**，但以下场景仍需要本地镜像：

```mermaid
flowchart LR
    subgraph Truth["真相源（AI 日常读写）"]
        SB[AGS Sandbox]
        COS[(COS)]
        SB ---|COSFS 挂载| COS
    end

    SC[Sidecar<br/>POST /materialize]
    Mirror["tmp/code_output/<br/>workspaceId/"]

    Deploy[复制到 code_deploy/<br/>部署]
    Zip[打包 zip<br/>用户下载]

    SB -->|Sidecar 读文件| SC
    SC -->|全量 sync| Mirror
    SC -->|仅 dist sync| Mirror
    Mirror --> Deploy
    Mirror --> Zip
```

> 说明：materialize 不是 COS 直写本地，而是 **Sidecar 从沙箱读文件 → Java 写本地镜像目录**。

| 操作 | 是否 materialize | 说明 |
|---|---|---|
| AI read/write/modify | 否 | 全程走沙箱，不碰本地 |
| AI 生成结束预览构建 | 是（dist） | 可选，把构建产物拉回本地 |
| 用户部署 | 是（dist） | 从本地 dist 复制到部署目录 |
| 用户下载源码 | 是（全量） | `ensureLocalProject` 拉回源码再 zip |

### 2.6 组件分层（不变）

```mermaid
flowchart TB
    subgraph Agent["AI 智能体"]
        LLM[LLM + Tool Calling]
    end

    subgraph Backend["后端（控制面）"]
        Tools[FileRead / Write / Modify / Delete / ReadDir]
        Mgr[AgsSandboxManager]
        Storage{WorkspaceStorage<br/>接口}
        Local[LocalWorkspaceStorage<br/>路径 A]
        Ags[AgsWorkspaceStorage<br/>路径 B]
    end

    subgraph Sidecar["Python Sidecar（仅路径 B）"]
        API[FastAPI /read /write /build /materialize]
        SDK[e2b-code-interpreter]
    end

    subgraph Cloud["腾讯云（仅路径 B）"]
        SB[Sandbox 实例]
        COS[(COS 挂载)]
    end

    LLM --> Tools --> Mgr --> Storage
    Storage --> Local
    Storage --> Ags
    Ags -->|HTTP| API --> SDK --> SB
    SB <-->|COSFS| COS
```

### 分层职责

| 层级 | 组件 | 职责 |
|---|---|---|
| Tool 层 | `FileXxxTool` | 暴露给 LLM 的 5 个文件操作，只做参数转发 |
| Manager 层 | `AgsSandboxManager` | **唯一业务入口**：文件 CRUD、构建、部署前同步、下载前拉取 |
| Storage 层 | `LocalWorkspaceStorage` / `AgsSidecarClient` | 本地磁盘 vs AGS 的实现切换 |
| crispix-tool 层 | `src/routes/workspace.py` + `src/ags/sandbox_manager.py` | 创建沙箱、COS SubPath 隔离、调 E2B files/commands API；**与搜索 API 同进程同端口** |
| 持久层 | COS | 挂载到沙箱 `/mnt/cos`，按 workspaceId 分子目录 |

---

## 3. 需要拷贝的文件清单

从本仓库复制以下目录/文件到新项目，按包名改 namespace 即可：

```
crispix-tool/（单服务，默认 8000）
  src/routes/workspace.py      # AGS 工作区 HTTP API（/read、/write、/exec …）
  src/ags/sandbox_manager.py   # 沙箱生命周期 + E2B SDK
  src/routes/search.py         # 联网搜索 / 抓取（与 workspace 同进程）

src/.../config/
  AgentWorkspaceProperties.java   # mode: local|sandbox
  GenieConfig.java                # crispix_tool_url

src/.../agent/storage/
  LocalWorkspaceStorage.java      # 本地 tmp 实现
  AgsSidecarClient.java           # crispix-tool HTTP 客户端（复用 crispix_tool_url）

src/.../manager/
  AgsSandboxManager.java          # 统一 Manager

src/.../util/
  SandboxPathUtils.java           # 路径规范化（/mnt/cos/ 等前缀剥离）
```

**可选（与本项目业务绑定）：**

- `VueProjectBuilder.java` — 本地 npm 构建；若你的智能体是 Python 项目，可换成 `PythonProjectBuilder` 或在 Sidecar 增加 `/build-python`

---

## 4. 核心概念

### 4.1 workspaceId（工作区 ID）

每个智能体会话 / 项目用唯一 ID 隔离文件，本项目中为 `appId`：

```
沙箱内路径:  /mnt/cos/src/main.py
COS 路径:     bucket/workspaces/{workspaceId}/src/main.py
本地镜像路径: {local-root}/{workspaceId}/
```

迁移时可改为 `sessionId`、`projectId`、`userId_taskId` 等，**三处保持一致**：

1. crispix-tool 创建沙箱时的 `subPath`
2. Manager / Storage 所有方法的 ID 参数
3. Tool 的 `@ToolMemoryId`（或等价会话上下文）

### 4.2 双模式开关

```yaml
autobots:
  autoagent:
    crispix_tool_url: http://127.0.0.1:8000   # 搜索 + AGS 工作区共用
    agent:
      workspace:
        mode: local              # local | sandbox
        request-timeout-seconds: 300
        local-root: tmp/workspace
```

| `workspace.mode` | 行为 |
|---|---|
| `local` | `LocalWorkspaceStorage`，直接读写 `local-root` |
| `sandbox` | `AgsSidecarClient`，HTTP 调 crispix-tool 的 `/read` `/write` 等，文件在沙箱 + COS |

### 4.3 materialize（物化到本地）

沙箱里的文件在 COS 上，但**部署 / 打包下载**可能需要本地目录。  
`materializeToLocal(workspaceId, subPath)` 从 Sidecar 拉文件写到本地：

- `subPath = ""` → 同步整个工作区（下载源码）
- `subPath = "dist"` → 只同步构建产物（部署静态站）

---

## 5. 腾讯云 AGS 控制台配置

参考官方文档：

- [快速入门](https://cloud.tencent.com/document/product/1814/123816)
- [用 E2B SDK 跑代码](https://cloud.tencent.com/document/product/1814/132253)
- [存储挂载 SubPath](https://cloud.tencent.com/document/product/1814/132215)
- [COS 挂载 COSFS](https://cloud.tencent.com/document/product/1814/126941)

### 5.1 创建沙箱 Tool（codeinterpreter）

| 配置项 | 建议值 | 说明 |
|---|---|---|
| 工具类型 | `codeinterpreter` | 支持文件 + 命令 |
| 网络 | **公网** | npm / pip 需要 |
| CAM 角色 | 新建 AGS 载体角色 + COS 读写策略 | 让沙箱访问 COS |
| 存储类型 | COS | |
| 名称 | `crispix`（示例） | **必须与 Sidecar `AGS_COS_MOUNT_NAME` 一致** |
| 存储桶 | 你的 bucket | 建议单独前缀，如 `/workspaces` |
| 挂载路径 | `/mnt/workspace` | 必填；不能填 `/workspace` 根路径 |
| 读写 | 读写 | AI 需要 write/modify/delete |

### 5.2 SubPath 隔离（多租户）

创建沙箱实例时通过 `metadata["x-mounts"]` 传入（E2B SDK 兼容写法）：

```python
import json
from e2b_code_interpreter import Sandbox

mounts = [{
    "name": "crispix",              # = Tool 里配置的存储名称
    "mountPath": "/mnt/workspace",  # = Tool 里配置的挂载路径
    "readOnly": False,
    "subPath": str(workspace_id),   # 每个会话/项目独立子目录
}]
sandbox = Sandbox.create(
    template="crispix",             # = Tool 名称 / 模板别名
    metadata={"x-mounts": json.dumps(mounts)},
)
```

同一 Tool 下不同 `subPath` → COS 上不同目录，实例间互不可见。

---

## 6. Python Sidecar

### 6.1 依赖

```txt
fastapi>=0.115.0
uvicorn[standard]>=0.32.0
e2b-code-interpreter>=1.0.0
pydantic>=2.0.0
```

### 6.2 环境变量

| 变量 | 必填 | 说明 |
|---|---|---|
| `E2B_API_KEY` | 是 | AGS 控制台 API Key |
| `E2B_DOMAIN` | 是 | 如 `ap-guangzhou.tencentags.com`（不要带 `https://`） |
| `AGS_TEMPLATE` | 是 | 沙箱 Tool 名称 |
| `AGS_COS_MOUNT_NAME` | 是 | Tool 里 COS 挂载的「名称」字段 |
| `AGS_WORKSPACE_MOUNT_PATH` | 否 | 默认 `/mnt/cos`（与 AGS 控制台挂载路径一致） |

> **注意**：AGS 工作区 API 已合并进 **crispix-tool 主服务**（默认端口 **8000**），不再单独启动 `ags-sidecar`（8765）。

### 6.3 HTTP API 契约

所有文件操作请求体均含 `workspaceId`（字符串）。

#### 通用响应（read/write/modify/delete/list/build）

```json
{
  "success": true,
  "result": "文件写入成功: src/App.vue",
  "error": null
}
```

#### POST `/read`

```json
{ "workspaceId": "session-abc", "relativeFilePath": "src/App.vue" }
```

#### POST `/write`

```json
{ "workspaceId": "session-abc", "relativeFilePath": "src/App.vue", "content": "..." }
```

#### POST `/modify`

```json
{
  "workspaceId": "session-abc",
  "relativeFilePath": "src/App.vue",
  "oldContent": "foo",
  "newContent": "bar"
}
```

#### POST `/delete`

```json
{ "workspaceId": "session-abc", "relativeFilePath": "src/old.vue" }
```

#### POST `/list`

```json
{ "workspaceId": "session-abc", "relativeDirPath": "src" }
```

返回 `result` 为缩进目录树文本（已过滤 `node_modules`、`.git` 等）。

#### POST `/build`

```json
{ "workspaceId": "session-abc" }
```

在 `/mnt/cos` 执行 `npm install && npm run build`（可按项目改为 pip / make 等）。

#### POST `/materialize`

```json
{ "workspaceId": "session-abc", "subPath": "dist" }
```

响应：

```json
{
  "success": true,
  "files": [
    { "relativePath": "dist/index.html", "encoding": "utf-8", "content": "..." },
    { "relativePath": "dist/assets/app.js", "encoding": "base64", "content": "..." }
  ]
}
```

#### DELETE `/sandbox/{workspaceId}`

关闭并释放沙箱实例（可选，用于会话结束清理）。

#### GET `/workspace/health`

AGS 工作区健康检查（与 `GET /health`、`GET /ready` 同属 crispix-tool）。

### 6.4 沙箱生命周期

crispix-tool 内存缓存 `workspaceId → Sandbox`：

- 首次请求某 `workspaceId` 时 `Sandbox.create` + 挂载 COS SubPath
- 同 `workspaceId` 后续请求复用同一实例（保证 npm 安装的 node_modules 仍在）
- 进程重启后缓存丢失，但 COS 数据仍在，会创建新实例继续读写同一 SubPath

**生产建议：**

- crispix-tool 多实例时用 Redis 存 `sandboxId`，或接受「重启 = 重建沙箱」
- 会话结束调 `DELETE /sandbox/{id}` 释放资源
- 设置沙箱 idle 超时（AGS 控制台 / API）

### 6.5 启动

```powershell
cd crispix-tool
.\.venv\Scripts\Activate.ps1
pip install -e ".[dev]"

# 环境变量见 crispix-tool/.env（E2B_API_KEY、E2B_DOMAIN、AGS_*）
uvicorn src.main:app --host 0.0.0.0 --port 8000
```

Java 后端只需配置一个地址：

```yaml
crispix_tool_url: http://127.0.0.1:8000
agent.workspace.mode: sandbox
```

---

## 7. Java 层设计

### 7.1 WorkspaceStorage 接口

```java
public interface WorkspaceStorage {
    String readFile(Long workspaceId, String relativeFilePath);
    String writeFile(Long workspaceId, String relativeFilePath, String content);
    String modifyFile(Long workspaceId, String relativeFilePath, String oldContent, String newContent);
    String deleteFile(Long workspaceId, String relativeFilePath);
    String readDir(Long workspaceId, String relativeDirPath);
    boolean buildProject(Long workspaceId);
    void materializeToLocal(Long workspaceId, String relativeSubPath);
    String getLocalProjectPath(Long workspaceId);
    default void ensureLocalProject(Long workspaceId) {}
}
```

- **返回值全是 String**（给 AI 看的成功/失败文案），不抛异常给 Tool 层
- `materializeToLocal` 可抛业务异常（给后端接口用）

### 7.2 LocalWorkspaceStorage

- 根目录：`{user.dir}/tmp/code_output/{projectPrefix}_{workspaceId}/`
- 实现标准 Java NIO 读写
- `buildProject` 返回 `false`（构建由 Manager 调本地 Builder）

### 7.3 AgsWorkspaceStorage

- 用 Spring `RestClient` POST 到 Sidecar
- `materializeToLocal`：调 `/materialize`，按 `encoding` 写本地文件（utf-8 / base64）
- `ensureLocalProject`：本地无 `package.json`（或你的标志性文件）时拉全量

### 7.4 AgsSandboxManager（统一入口）

**所有业务代码只依赖 Manager，不直接依赖 Storage / Sidecar。**

| 方法 | 用途 |
|---|---|
| `readFile` / `writeFile` / `modifyFile` / `deleteFile` / `readDir` | 转发给 Tool |
| `isAgsEnabled()` | 判断是否沙箱模式 |
| `finishXxxGeneration(id)` | 生成结束：构建 + materialize（按业务定制） |
| `ensureLocalProjectForDownload(id, type)` | 下载前拉源码 |
| `resolveDeploySourceDir(id, type, localPath)` | 部署前构建 + 返回产物目录 |

Tool 层示例（LangChain4j）：

```java
@Component
public class FileReadTool extends BaseTool {
    @Resource
    private AgsSandboxManager agsSandboxManager;

    @Tool("读取指定路径的文件内容")
    public String readFile(
            @P("文件的相对路径") String relativeFilePath,
            @ToolMemoryId Long appId
    ) {
        return agsSandboxManager.readFile(appId, relativeFilePath);
    }
}
```

### 7.5 Bean 切换

```java
@Bean
@ConditionalOnProperty(name = "ags.enabled", havingValue = "false", matchIfMissing = true)
public WorkspaceStorage localWorkspaceStorage() {
    return new LocalWorkspaceStorage();
}

@Bean
@ConditionalOnProperty(name = "ags.enabled", havingValue = "true")
public WorkspaceStorage agsWorkspaceStorage(AgsProperties props) {
    // RestClient + 超时配置
    return new AgsWorkspaceStorage(props, restClient);
}
```

---

## 8. 纯 Python 智能体如何复用

若新项目**没有 Java**，可以：

### 方案 A：Python Agent 直接调 crispix-tool HTTP

与 Java 的 `AgsSidecarClient` 相同，用 `httpx` / `requests` 调 `/read` `/write` 等，Tool 函数里封装即可：

```python
import httpx

CRISPIX_TOOL = "http://127.0.0.1:8000"

def tool_read_file(workspace_id: str, path: str) -> str:
    r = httpx.post(f"{CRISPIX_TOOL}/read", json={
        "workspaceId": workspace_id,
        "relativeFilePath": path,
    }, timeout=60)
    data = r.json()
    return data.get("result") or data.get("error", "unknown error")
```

### 方案 B：Python Agent 内嵌 E2B SDK（不经过 HTTP）

适合单进程 Python 服务，直接 import `src.ags.sandbox_manager`：

```python
from src.ags.sandbox_manager import read_file, write_file

def tool_write_file(workspace_id: str, path: str, content: str) -> str:
    return write_file(workspace_id, path, content)
```

**crispix-tool 单服务的价值：** Java / 多语言后端统一 HTTP 协议；搜索与工作区同端口；沙箱实例缓存集中管理。

### 方案 C：LangGraph / OpenAI Agents / 其他框架

1. 按 [file-system-tools.md](./file-system-tools.md) 定义 5 个 Tool 语义
2. Tool 实现层指向 `AgsSandboxManager`（Java）或 Sidecar HTTP（Python）
3. 会话上下文传入 `workspaceId`

---

## 9. 迁移到新项目的步骤

### Step 1：拷贝代码

按第 3 节清单复制，修改包名 / 模块名。

### Step 2：定义 workspaceId

选定 ID 来源（用户 ID、会话 ID、任务 ID），替换所有 `appId` 命名（可选但建议统一）。

### Step 3：配置 AGS + COS

完成第 5 节控制台配置，记录 Tool 名称、挂载名称、挂载路径。

### Step 4：部署 crispix-tool

与后端同 VPC / 同机部署，保证后端能访问 `crispix_tool_url`（默认 8000）。

### Step 5：接 Tool

- 实现 5 个文件 Tool，只调 `AgsSandboxManager`
- `@ToolMemoryId` 绑定 workspaceId
- 删除 Tool 内所有直接 `Files.read/write` 逻辑

### Step 6：接业务流程

在以下时机调 Manager（按需要裁剪）：

| 时机 | Manager 方法 |
|---|---|
| AI 生成结束 | `finishVueGeneration(id)` 或自定义 finish |
| 用户部署 | `resolveDeploySourceDir(...)` |
| 用户下载 | `ensureLocalProjectForDownload(...)` |

### Step 7：验证

1. `workspace.mode=local`：本地模式 Tool 正常
2. 启动 crispix-tool + `workspace.mode=sandbox`：write → read → list 闭环
3. COS 控制台查看 `workspaces/{id}/` 是否有文件
4. materialize 后本地目录是否正确
5. （如有）build / deploy 链路

---

## 10. 扩展点

| 需求 | 改哪里 |
|---|---|
| 改工作区本地根目录 | `WorkspacePathHelper` / `AppConstant.CODE_OUTPUT_ROOT_DIR` |
| Python 项目构建 | Sidecar `/build` 改为 `pip install && pytest`；Manager 增加对应方法 |
| 增加 `runCommand` Tool | Sidecar 新增 `/exec`；Manager 封装；注意命令白名单 |
| 文件大小限制 | Sidecar read/write 前 `stat` 检查；LocalStorage 同步限制 |
| 多 Sidecar 负载均衡 | `AgsProperties` 改 URL 列表 + 客户端轮询 / 按 workspaceId 哈希 |
| 沙箱持久化到 Redis | Sidecar `_sandboxes` 改为 Redis 存 sandboxId |
| 不用 COS、仅沙箱临时盘 | 去掉 `x-mounts`，接受实例销毁丢数据（仅适合 demo） |

---

## 11. 安全要点

1. **路径穿越**：Sidecar / LocalStorage 均拒绝 `..`，只接受相对路径
2. **不暴露绝对路径给 AI**：Tool 返回值只用相对路径
3. **delete 白名单**：禁止删 `package.json`、`main.py` 等关键文件（见 `FileDeleteTool`）
4. **命令执行**：若扩展 `/exec`，必须白名单，禁止任意 shell
5. **Sidecar 网络**：仅内网访问，不要公网暴露无鉴权的 Sidecar
6. **CAM 最小权限**：COS 策略只授予 workspace 前缀

---

## 12. 与本项目文件的对应关系

| 文档概念 | 本仓库路径 |
|---|---|
| Sidecar | `ags-sidecar/main.py` |
| Manager | `manager/AgsSandboxManager.java` |
| Storage 接口 | `core/storage/WorkspaceStorage.java` |
| 本地实现 | `core/storage/LocalWorkspaceStorage.java` |
| AGS 实现 | `core/storage/AgsWorkspaceStorage.java` |
| 配置 | `config/AgsProperties.java`、`config/WorkspaceStorageConfig.java` |
| Tool 示例 | `ai/tools/File*.java` |
| 配置示例 | `resources/application-ags-sample.yml` |
| Tool 语义 | `docs/file-system-tools.md` |

---

## 13. 常见问题

**Q：后端要不要装进沙箱？**  
A：不要。后端是控制面；沙箱只跑 untrusted 代码和文件 IO。

**Q：Java 能否直接用 E2B SDK？**  
A：AGS 数据面官方主推 Python E2B SDK；Java 走 Sidecar 或腾讯云 Java API（控制面启停实例）。

**Q：本地开发必须开 AGS 吗？**  
A：不必。`ags.enabled=false` 时用本地目录，与线上一套 Tool / Manager 代码。

**Q：Sidecar 挂了怎么办？**  
A：`AgsWorkspaceStorage` 会返回 `"Sidecar 调用失败: ..."` 字符串；可加重试 / 熔断。

**Q：materialize 大项目会不会很慢？**  
A：会。应对：只 materialize 必要子路径（如 `dist`）；或 Sidecar 改 tar.gz 流式下载；或部署直接从 COS 读。

---

## 14. 最小可运行闭环（Checklist）

- [ ] AGS Tool 已创建，COS 挂载名称 / 路径与 Sidecar 环境变量一致
- [ ] Sidecar `GET /health` 返回 ok
- [ ] Spring `ags.enabled=true` 且能连 Sidecar
- [ ] AI 调用 `writeFile` 后 COS 出现对应对象
- [ ] AI 调用 `readFile` 能读回内容
- [ ] `materialize` 后本地目录有文件
- [ ] （可选）`build` 在沙箱内成功，`dist` 可部署

完成以上步骤，即可在任何智能体项目中复用本套 **「Tool → Manager → Storage → Sidecar → AGS + COS」** 架构。
