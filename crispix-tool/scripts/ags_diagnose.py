"""小白向 AGS 诊断：逐步验证创建沙箱、写文件、读文件、执行命令。"""

from __future__ import annotations

import json
import os
import sys
import time

from dotenv import load_dotenv

load_dotenv()

os.environ["E2B_API_KEY"] = os.getenv("E2B_API_KEY", "")
os.environ["E2B_DOMAIN"] = os.getenv("E2B_DOMAIN", "ap-guangzhou.tencentags.com")

TEMPLATE = os.getenv("AGS_TEMPLATE", "")
MOUNT_NAME = os.getenv("AGS_COS_MOUNT_NAME", "")
MOUNT_PATH = os.getenv("AGS_WORKSPACE_MOUNT_PATH", "/mnt/cos")
WORKSPACE_ID = "diag-test-001"


def step(title: str) -> None:
    print(f"\n{'='*60}\n{title}\n{'='*60}")


def main() -> int:
    step("0. 当前配置（来自 .env）")
    print(f"  E2B_API_KEY     = {(os.environ.get('E2B_API_KEY') or '')[:20]}...")
    print(f"  E2B_DOMAIN      = {os.environ.get('E2B_DOMAIN')}")
    print(f"  AGS_TEMPLATE    = {TEMPLATE!r}  ← 必须是控制台 Tool 名称/ID")
    print(f"  AGS_COS_MOUNT   = {MOUNT_NAME!r}  ← 必须是 Tool 里 StorageMount 的 Name")
    print(f"  AGS_MOUNT_PATH  = {MOUNT_PATH!r}  ← 必须是 Tool 里配置的挂载路径")

    if not TEMPLATE:
        print("\n[FAIL] AGS_TEMPLATE 为空，请在 .env 填写控制台 Tool 名称")
        return 1

    from e2b_code_interpreter import Sandbox

    step("1. 创建沙箱（不带 COS 挂载，最小验证）")
    try:
        sb_plain = Sandbox.create(template=TEMPLATE, timeout=120)
        print(f"  OK sandbox_id = {sb_plain.sandbox_id}")
    except Exception as e:
        print(f"  FAIL: {e}")
        print("\n  → 若报 SandboxTool not found：AGS_TEMPLATE 填错了，去控制台复制 Tool 名称")
        return 1

    step("2. 在沙箱里执行 Python（官方文档最小示例）")
    try:
        result = sb_plain.run_code("print('hello from AGS')")
        text = getattr(result, "text", None) or getattr(result, "logs", None) or str(result)
        print(f"  run_code 结果: {text!r}")
    except Exception as e:
        print(f"  run_code 异常: {e}")
        print("  （run_code 失败不影响 files/commands，我们的项目主要用后者）")

    step("3. 执行 shell 命令 ls /")
    try:
        r = sb_plain.commands.run("ls -la /", timeout=30)
        print(f"  exit_code={r.exit_code}")
        print(f"  stdout={ (r.stdout or '')[:300] }")
    except Exception as e:
        print(f"  FAIL: {e}")

    try:
        sb_plain.kill()
    except Exception:
        pass

    step("4. 创建沙箱（带 COS SubPath 挂载，与项目一致）")
    mounts = [
        {
            "name": MOUNT_NAME,
            "mountPath": MOUNT_PATH,
            "readOnly": False,
            "subPath": WORKSPACE_ID,
        }
    ]
    print(f"  x-mounts = {json.dumps(mounts, ensure_ascii=False)}")
    try:
        sb = Sandbox.create(
            template=TEMPLATE,
            timeout=120,
            metadata={"x-mounts": json.dumps(mounts)},
        )
        print(f"  OK sandbox_id = {sb.sandbox_id}")
    except Exception as e:
        print(f"  FAIL: {e}")
        print(f"\n  → 若挂载失败：检查 AGS_COS_MOUNT_NAME={MOUNT_NAME!r} 是否与控制台 StorageMount.Name 一致")
        print(f"  → 检查 AGS_WORKSPACE_MOUNT_PATH={MOUNT_PATH!r} 是否与控制台 MountPath 一致")
        return 1

    step(f"5. 检查挂载目录 {MOUNT_PATH} 是否存在")
    try:
        r = sb.commands.run(f"ls -la {MOUNT_PATH}", cwd="/", timeout=30)
        print(f"  exit_code={r.exit_code}")
        print(f"  stdout:\n{r.stdout or '(empty)'}")
        print(f"  stderr:\n{r.stderr or '(empty)'}")
        if r.exit_code != 0:
            print(f"\n  → 目录不存在！控制台 MountPath 可能不是 {MOUNT_PATH}")
    except Exception as e:
        print(f"  FAIL: {e}")

    step("6. 写文件 → 读文件（项目实际用的 API）")
    test_file = f"{MOUNT_PATH}/hello.txt"
    content = f"test at {time.time()}"
    try:
        sb.files.write(test_file, content)
        print(f"  write OK: {test_file}")
        read_back = sb.files.read(test_file)
        print(f"  read OK:  {read_back!r}")
        if read_back != content:
            print("  [WARN] 读回内容不一致")
    except Exception as e:
        print(f"  FAIL: {e}")
        print(f"\n  → 写文件失败通常是因为 COS 挂载名或路径不对")
        sb.kill()
        return 1

    step("7. 在挂载目录执行 python 读文件")
    try:
        r = sb.commands.run(
            f"python3 -c \"print(open('{MOUNT_PATH}/hello.txt').read())\"",
            cwd=MOUNT_PATH,
            timeout=60,
        )
        print(f"  exit_code={r.exit_code}")
        print(f"  stdout={r.stdout!r}")
        print(f"  stderr={r.stderr!r}")
        if r.exit_code != 0:
            print("  [FAIL] exec 失败")
            sb.kill()
            return 1
    except Exception as e:
        print(f"  FAIL: {e}")
        sb.kill()
        return 1

    sb.kill()
    step("[PASS] 全部关键步骤通过！")
    print("  接下来重启 crispix-tool，再跑 scripts/test_sandbox_e2e.py")
    return 0


if __name__ == "__main__":
    sys.exit(main())
