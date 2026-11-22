# crispix-tool API 测试命令

> 预设 Base URL：`http://localhost:8000`，如需修改端口请全文替换。

---

## 目录

- [1. 系统健康检查](#1-系统健康检查)
- [2. 搜索接口](#2-搜索接口)
  - [2.1 文本搜索](#21-文本搜索)
  - [2.2 以图搜图](#22-以图搜图)
  - [2.3 文搜图](#23-文搜图)
  - [2.4 网页抓取](#24-网页抓取)
- [3. 沙箱接口（一键测试脚本）](#3-沙箱接口一键测试脚本)
- [4. 沙箱接口（逐个测试）](#4-沙箱接口逐个测试)
  - [4.1 沙箱健康检查](#41-沙箱健康检查)
  - [4.2 Bash 命令执行](#42-bash-命令执行)
  - [4.3 文件写入](#43-文件写入)
  - [4.4 文件读取](#44-文件读取)
  - [4.5 文件编辑](#45-文件编辑)
  - [4.6 列出目录](#46-列出目录)
  - [4.7 删除文件](#47-删除文件)
  - [4.8 生成下载链接](#48-生成下载链接)
- [5. 边界测试](#5-边界测试)
  - [5.1 空命令](#51-空命令)
  - [5.2 读取不存在的文件](#52-读取不存在的文件)
  - [5.3 编辑不存在的文件](#53-编辑不存在的文件)
  - [5.4 编辑多处匹配](#54-编辑多处匹配)
  - [5.5 编辑无匹配](#55-编辑无匹配)
- [6. 完整场景测试](#6-完整场景测试)
  - [6.1 Agent 写代码 → 执行 → 查看结果](#61-agent-写代码--执行--查看结果)
  - [6.2 多 session 隔离](#62-多-session-隔离)

---

## 1. 系统健康检查

```bash
# 基础存活检查
curl -s http://localhost:8000/health | python -m json.tool

# Provider 就绪检查（含 sandbox）
curl -s http://localhost:8000/ready | python -m json.tool
```

**预期响应（/health）**：

```json
{
  "status": "ok"
}
```

**预期响应（/ready）**：

```json
{
  "status": "ok",
  "providers": {
    "volcengine": "ok",
    "tavily": "ok",
    "aliyun": "ok",
    "aliyun-text-to-image": "ok",
    "firecrawl": "ok",
    "sandbox": "ok"
  }
}
```

---

## 2. 搜索接口

### 2.1 文本搜索

```bash
curl -s -X POST http://localhost:8000/api/v1/search/web \
  -H "Content-Type: application/json" \
  -d '{"query": "Python FastAPI 最佳实践", "max_results": 3, "topic": "general"}' \
  | python -m json.tool
```

**预期响应**（部分字段）：

```json
{
  "results": [
    {
      "title": "...",
      "url": "https://...",
      "snippet": "...",
      "source": "volcengine",
      "score": null
    }
  ],
  "provider_used": "volcengine",
  "fallback_triggered": false,
  "latency_ms": 1234.5
}
```

### 2.2 以图搜图

```bash
curl -s -X POST http://localhost:8000/api/v1/search/image \
  -H "Content-Type: application/json" \
  -d '{"image_url": "https://img.alicdn.com/imgextra/i4/O1CN01YbrnSS1qtmsAkw0Ud_!!6000000005554-2-tps-788-450.png", "description": "找相似风格的风景图"}' \
  | python -m json.tool
```

### 2.3 文搜图

```bash
curl -s -X POST http://localhost:8000/api/v1/search/text-to-image \
  -H "Content-Type: application/json" \
  -d '{"query": "适合做 PPT 封面的科技感背景图", "max_results": 3}' \
  | python -m json.tool
```

### 2.4 网页抓取

```bash
curl -s -X POST http://localhost:8000/api/v1/search/fetch \
  -H "Content-Type: application/json" \
  -d '{"url": "https://example.com", "mode": "markdown"}' \
  | python -m json.tool
```

---

## 3. 沙箱接口（一键测试脚本）

```bash
# 复制整段到终端执行，自动测试 8 个沙箱端点
# 所有操作使用同一个 session_id，验证 session 复用

SESSION="test-session-$(date +%s)"

echo "=== 1. 沙箱健康检查 ==="
curl -s http://localhost:8000/v1/sandbox/health | python -m json.tool

echo ""
echo "=== 2. 写入文件 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/file/write \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/hello.py\",\"content\":\"print('hello world')\\nprint('hello e2b')\"}" \
  | python -m json.tool

echo ""
echo "=== 3. 读取文件 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/file/read \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/hello.py\"}" \
  | python -m json.tool

echo ""
echo "=== 4. 执行 Bash ==="
curl -s -X POST http://localhost:8000/v1/sandbox/bash/exec \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"command\":\"python3 /home/user/hello.py\"}" \
  | python -m json.tool

echo ""
echo "=== 5. 编辑文件 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/file/edit \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/hello.py\",\"old_string\":\"print('hello world')\",\"new_string\":\"print('hello world from E2B')\"}" \
  | python -m json.tool

echo ""
echo "=== 6. 验证编辑结果 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/bash/exec \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"command\":\"python3 /home/user/hello.py\"}" \
  | python -m json.tool

echo ""
echo "=== 7. 列出目录 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/file/list \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"dir_path\":\"/home/user\",\"depth\":1}" \
  | python -m json.tool

echo ""
echo "=== 8. 生成下载链接 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/file/download-url \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/hello.py\"}" \
  | python -m json.tool

echo ""
echo "=== 9. 删除文件 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/file/remove \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/hello.py\"}" \
  | python -m json.tool

echo ""
echo "=== 10. 验证删除 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/file/read \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/hello.py\"}" \
  | python -m json.tool

echo ""
echo "=== 全部测试完成，session: $SESSION ==="
```

---

## 4. 沙箱接口（逐个测试）

> 以下命令使用固定 `session_id`，方便手动逐个测试。所有命令共享同一个沙箱实例。

```bash
# 预设 session_id，方便复制粘贴
SESSION="req-test-001"
```

### 4.1 沙箱健康检查

```bash
curl -s http://localhost:8000/v1/sandbox/health | python -m json.tool
```

**预期响应**：

```json
{
  "status": "ok",
  "cached_sessions": 0
}
```

### 4.2 Bash 命令执行

```bash
# 基本命令
curl -s -X POST http://localhost:8000/v1/sandbox/bash/exec \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"command\":\"echo hello && python3 --version\"}" \
  | python -m json.tool

# 多行命令（创建文件）
curl -s -X POST http://localhost:8000/v1/sandbox/bash/exec \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"command\":\"cat > /home/user/test.txt << 'EOF'\nline1\nline2\nline3\nEOF\ncat /home/user/test.txt\"}" \
  | python -m json.tool

# 查看系统信息
curl -s -X POST http://localhost:8000/v1/sandbox/bash/exec \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"command\":\"uname -a && whoami && pwd\"}" \
  | python -m json.tool
```

**预期响应**：

```json
{
  "exit_code": 0,
  "stdout": "hello\nPython 3.11.x\n",
  "stderr": ""
}
```

### 4.3 文件写入

```bash
# 写入 Python 脚本
curl -s -X POST http://localhost:8000/v1/sandbox/file/write \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/script.py\",\"content\":\"import sys\nprint('Hello from', sys.version)\"}" \
  | python -m json.tool

# 写入 HTML 文件（自动创建父目录）
curl -s -X POST http://localhost:8000/v1/sandbox/file/write \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/workspace/report.html\",\"content\":\"<html><body><h1>Report</h1><p>Generated by E2B</p></body></html>\"}" \
  | python -m json.tool
```

**预期响应**：

```json
{
  "success": true,
  "file_path": "/home/user/script.py"
}
```

### 4.4 文件读取

```bash
curl -s -X POST http://localhost:8000/v1/sandbox/file/read \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/script.py\"}" \
  | python -m json.tool
```

**预期响应**：

```json
{
  "success": true,
  "content": "import sys\nprint('Hello from', sys.version)",
  "file_path": "/home/user/script.py"
}
```

### 4.5 文件编辑

```bash
# 先写入一个文件做编辑测试
curl -s -X POST http://localhost:8000/v1/sandbox/file/write \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/config.py\",\"content\":\"DEBUG = False\nHOST = 'localhost'\nPORT = 8080\"}" \
  | python -m json.tool

# 编辑：替换 DEBUG 值
curl -s -X POST http://localhost:8000/v1/sandbox/file/edit \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/config.py\",\"old_string\":\"DEBUG = False\",\"new_string\":\"DEBUG = True\"}" \
  | python -m json.tool

# 验证编辑结果
curl -s -X POST http://localhost:8000/v1/sandbox/file/read \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/config.py\"}" \
  | python -m json.tool
```

**预期响应**：

```json
{
  "success": true,
  "file_path": "/home/user/config.py"
}
```

### 4.6 列出目录

```bash
# 默认 depth=1
curl -s -X POST http://localhost:8000/v1/sandbox/file/list \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"dir_path\":\"/home/user\",\"depth\":1}" \
  | python -m json.tool

# 递归 depth=2
curl -s -X POST http://localhost:8000/v1/sandbox/file/list \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"dir_path\":\"/home/user\",\"depth\":2}" \
  | python -m json.tool
```

**预期响应**：

```json
{
  "success": true,
  "files": [
    {"name": "script.py", "type": "file", "path": "/home/user/script.py"},
    {"name": "config.py", "type": "file", "path": "/home/user/config.py"},
    {"name": "workspace", "type": "directory", "path": "/home/user/workspace"}
  ]
}
```

### 4.7 删除文件

```bash
curl -s -X POST http://localhost:8000/v1/sandbox/file/remove \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/script.py\"}" \
  | python -m json.tool
```

**预期响应**：

```json
{
  "success": true,
  "file_path": "/home/user/script.py"
}
```

### 4.8 生成下载链接

```bash
curl -s -X POST http://localhost:8000/v1/sandbox/file/download-url \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/workspace/report.html\"}" \
  | python -m json.tool
```

**预期响应**：

```json
{
  "success": true,
  "url": "https://sandbox.e2b.app/files/xxx?signature=yyy",
  "file_path": "/home/user/workspace/report.html"
}
```

---

## 5. 边界测试

### 5.1 空命令

```bash
curl -s -X POST http://localhost:8000/v1/sandbox/bash/exec \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"command\":\"\"}" \
  | python -m json.tool
```

**预期**：HTTP 422（Pydantic 校验拒绝空字符串）

### 5.2 读取不存在的文件

```bash
curl -s -X POST http://localhost:8000/v1/sandbox/file/read \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/not-exist.txt\"}" \
  | python -m json.tool
```

**预期响应**：

```json
{
  "success": false,
  "error": "文件不存在: /home/user/not-exist.txt"
}
```

### 5.3 编辑不存在的文件

```bash
curl -s -X POST http://localhost:8000/v1/sandbox/file/edit \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/not-exist.txt\",\"old_string\":\"hello\",\"new_string\":\"world\"}" \
  | python -m json.tool
```

**预期响应**：

```json
{
  "success": false,
  "error": "文件不存在: /home/user/not-exist.txt"
}
```

### 5.4 编辑多处匹配

```bash
# 先写入含多行相同内容的文件
curl -s -X POST http://localhost:8000/v1/sandbox/file/write \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/duplicate.txt\",\"content\":\"hello\nhello\nhello\"}" \
  | python -m json.tool

# 尝试替换 "hello"（3 处匹配）
curl -s -X POST http://localhost:8000/v1/sandbox/file/edit \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/duplicate.txt\",\"old_string\":\"hello\",\"new_string\":\"hello world\"}" \
  | python -m json.tool
```

**预期响应**：

```json
{
  "success": false,
  "error": "找到 3 处匹配，请提供更精确的上下文使匹配唯一"
}
```

### 5.5 编辑无匹配

```bash
curl -s -X POST http://localhost:8000/v1/sandbox/file/edit \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/config.py\",\"old_string\":\"NOT_EXIST_STRING\",\"new_string\":\"replaced\"}" \
  | python -m json.tool
```

**预期响应**：

```json
{
  "success": false,
  "error": "未找到匹配的文本: NOT_EXIST_STRING"
}
```

---

## 6. 完整场景测试

### 6.1 Agent 写代码 → 执行 → 查看结果

模拟 Agent 写一个 Python 脚本并执行的工作流：

```bash
SESSION="scenario-$(date +%s)"

echo "=== Step 1: 写入脚本 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/file/write \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/fibonacci.py\",\"content\":\"def fib(n):\n    a, b = 0, 1\n    for _ in range(n):\n        print(a)\n        a, b = b, a + b\n\nfib(10)\"}" \
  | python -m json.tool

echo ""
echo "=== Step 2: 执行脚本 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/bash/exec \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"command\":\"python3 /home/user/fibonacci.py\"}" \
  | python -m json.tool

echo ""
echo "=== Step 3: 编辑脚本（修改 fib 参数）==="
curl -s -X POST http://localhost:8000/v1/sandbox/file/edit \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"file_path\":\"/home/user/fibonacci.py\",\"old_string\":\"fib(10)\",\"new_string\":\"fib(20)\"}" \
  | python -m json.tool

echo ""
echo "=== Step 4: 再次执行 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/bash/exec \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"command\":\"python3 /home/user/fibonacci.py\"}" \
  | python -m json.tool

echo ""
echo "=== Step 5: 列出工作目录 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/file/list \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION\",\"dir_path\":\"/home/user\"}" \
  | python -m json.tool
```

### 6.2 多 session 隔离

验证不同 session_id 对应不同的沙箱实例：

```bash
SESSION_A="isolation-test-a"
SESSION_B="isolation-test-b"

echo "=== Session A: 写入文件 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/file/write \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION_A\",\"file_path\":\"/home/user/a-only.txt\",\"content\":\"This file only exists in session A\"}" \
  | python -m json.tool

echo ""
echo "=== Session B: 尝试读取 Session A 的文件 ==="
curl -s -X POST http://localhost:8000/v1/sandbox/file/read \
  -H "Content-Type: application/json" \
  -d "{\"session_id\":\"$SESSION_B\",\"file_path\":\"/home/user/a-only.txt\"}" \
  | python -m json.tool

echo ""
echo "=== 预期：Session B 返回 success=false（文件不存在）==="
```

---

## 附：Windows PowerShell 用户注意事项

如果在 Windows 上使用 PowerShell 测试，curl 命令中的换行符 `\n` 需要特殊处理：

```powershell
# PowerShell 中定义变量
$SESSION = "test-ps-001"

# PowerShell 中执行 curl（注意：PowerShell 的 curl 是 Invoke-WebRequest 别名）
# 推荐使用 curl.exe 或此格式：
curl.exe -s -X POST http://localhost:8000/v1/sandbox/bash/exec `
  -H "Content-Type: application/json" `
  -d "{\"\"session_id\"\":\"\"$SESSION\"\",\"\"command\"\":\"\"echo hello\"\"}"
```

**推荐**：在 Windows 上使用 Git Bash 或 WSL 执行以上脚本，无需转义。