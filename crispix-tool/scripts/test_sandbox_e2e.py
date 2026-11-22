"""AGS 沙箱端到端测试：写入 → 读取 → 执行代码 → 列目录。"""

from __future__ import annotations

import json
import os
import sys
import time
from datetime import datetime

import httpx

BASE = os.getenv("CRISPIX_TOOL_URL", "http://127.0.0.1:8000")
WORKSPACE_ID = f"sandbox-test-{datetime.now().strftime('%Y%m%d-%H%M%S')}"


def post(path: str, payload: dict, timeout: float = 300.0) -> dict:
    r = httpx.post(f"{BASE}{path}", json=payload, timeout=timeout)
    print(f"\n>>> POST {path}")
    print(f"    payload: {json.dumps(payload, ensure_ascii=False)[:200]}")
    print(f"    status:  {r.status_code}")
    try:
        data = r.json()
    except Exception:
        print(f"    body:    {r.text[:500]}")
        raise
    print(f"    response: {json.dumps(data, ensure_ascii=False)[:500]}")
    return data


def main() -> int:
    print(f"workspaceId = {WORKSPACE_ID}")

    health = httpx.get(f"{BASE}/workspace/health", timeout=10).json()
    print(f"health: {health}")

    write = post(
        "/write",
        {
            "workspaceId": WORKSPACE_ID,
            "relativeFilePath": "hello.txt",
            "content": "hello from crispix sandbox test",
        },
    )
    if not write.get("success"):
        print("\n[FAIL] write")
        return 1

    read = post(
        "/read",
        {"workspaceId": WORKSPACE_ID, "relativeFilePath": "hello.txt"},
    )
    if not read.get("success") or "hello from crispix" not in (read.get("result") or ""):
        print("\n[FAIL] read")
        return 1

    exec_resp = post(
        "/exec",
        {
            "workspaceId": WORKSPACE_ID,
            "command": "python3 -c \"print('exec ok', open('hello.txt').read().strip())\"",
        },
        timeout=600.0,
    )
    if not exec_resp.get("success"):
        print("\n[FAIL] exec")
        return 1
    result = exec_resp.get("result") or {}
    if isinstance(result, dict):
        exit_code = result.get("exit_code")
        stdout = result.get("stdout", "")
        stderr = result.get("stderr", "")
        print(f"\nexec exit_code={exit_code}")
        print(f"stdout: {stdout!r}")
        print(f"stderr: {stderr!r}")
        if exit_code != 0 or "exec ok" not in stdout:
            print("\n[FAIL] exec command did not succeed")
            return 1

    listed = post(
        "/list",
        {"workspaceId": WORKSPACE_ID, "relativeDirPath": ""},
    )
    if not listed.get("success") or "hello.txt" not in (listed.get("result") or ""):
        print("\n[FAIL] list")
        return 1

    print("\n[PASS] sandbox write + read + exec + list all OK")
    return 0


if __name__ == "__main__":
    t0 = time.time()
    code = main()
    print(f"\nelapsed: {time.time() - t0:.1f}s")
    sys.exit(code)
