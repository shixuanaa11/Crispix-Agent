"""测试 COS 挂载：默认挂载 vs x-mounts SubPath。"""

from __future__ import annotations

import json
import os
import sys
import time

from dotenv import load_dotenv

load_dotenv(override=True)
os.environ["E2B_API_KEY"] = os.getenv("E2B_API_KEY", "")
os.environ["E2B_DOMAIN"] = os.getenv("E2B_DOMAIN", "ap-guangzhou.tencentags.com")

from e2b_code_interpreter import Sandbox  # noqa: E402

tpl = os.getenv("AGS_TEMPLATE", "")
print("key prefix:", os.environ["E2B_API_KEY"][:20])


def try_write(sb, path: str, label: str) -> bool:
    try:
        sb.files.write(path, f"content-{label}")
        back = sb.files.read(path)
        print(f"  [{label}] write/read OK: {back!r}")
        return True
    except Exception as exc:
        print(f"  [{label}] FAIL: {exc}")
        return False


def main() -> int:
    print("\n--- A: 不带 x-mounts（Tool 默认挂载）---")
    sb = Sandbox.create(template=tpl, timeout=120)
    for wait in (0, 3, 8):
        if wait:
            time.sleep(wait)
        r = sb.commands.run("ls -la /mnt/cos 2>&1; echo '---'; ls -la /mnt 2>&1", timeout=30)
        out = (r.stdout or "")[:400]
        print(f"  wait={wait}s exit={r.exit_code}:\n{out}")
    ok_a = try_write(sb, "/mnt/cos/default-test.txt", "default")
    sb.kill()

    print("\n--- B: 带 x-mounts SubPath ---")
    mounts = [
        {
            "name": os.getenv("AGS_COS_MOUNT_NAME", "crispix"),
            "mountPath": os.getenv("AGS_WORKSPACE_MOUNT_PATH", "/mnt/cos"),
            "readOnly": False,
            "subPath": "e2e-sub",
        }
    ]
    sb = Sandbox.create(
        template=tpl,
        timeout=120,
        metadata={"x-mounts": json.dumps(mounts)},
    )
    time.sleep(8)
    r = sb.commands.run("ls -la /mnt/cos 2>&1", timeout=30)
    print(f"  ls exit={r.exit_code} stdout={r.stdout!r} stderr={r.stderr!r}")
    ok_b = try_write(sb, "/mnt/cos/hello.txt", "subpath")
    if ok_b:
        r2 = sb.commands.run(
            "python3 -c \"print(open('hello.txt').read())\"",
            cwd="/mnt/cos",
            timeout=30,
        )
        print(f"  exec exit={r2.exit_code} stdout={r2.stdout!r}")
    sb.kill()

    if ok_a or ok_b:
        print("\n[PASS] at least one mount mode works")
        return 0
    print("\n[FAIL] both mount modes failed")
    return 1


if __name__ == "__main__":
    sys.exit(main())
