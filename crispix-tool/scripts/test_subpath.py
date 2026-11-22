"""验证 SubPath：先在 COS 创建前缀，再带 subPath 挂载。"""

import json
import os
import time

from dotenv import load_dotenv

load_dotenv(override=True)
os.environ["E2B_API_KEY"] = os.getenv("E2B_API_KEY", "")
os.environ["E2B_DOMAIN"] = os.getenv("E2B_DOMAIN", "ap-guangzhou.tencentags.com")

from e2b_code_interpreter import Sandbox

tpl = os.getenv("AGS_TEMPLATE")
ws = "ws-test-001"

print("Step1: 预创建 COS 子目录")
sb = Sandbox.create(template=tpl, timeout=120)
sb.files.write(f"/mnt/cos/{ws}/.keep", "1")
sb.kill()
time.sleep(2)

print("Step2: 带 subPath 挂载")
mounts = [
    {
        "name": "crispix",
        "mountPath": "/mnt/cos",
        "readOnly": False,
        "subPath": ws,
    }
]
sb = Sandbox.create(
    template=tpl, timeout=120, metadata={"x-mounts": json.dumps(mounts)}
)
time.sleep(5)
r = sb.commands.run("ls -la /mnt/cos", timeout=30)
print("ls exit", r.exit_code, "out", repr(r.stdout), "err", repr(r.stderr))

try:
    sb.files.write("/mnt/cos/hello.txt", "subpath-works")
    print("read", sb.files.read("/mnt/cos/hello.txt"))
    r2 = sb.commands.run(
        "python3 -c \"print(open('hello.txt').read())\"",
        cwd="/mnt/cos",
        timeout=30,
    )
    print("exec exit", r2.exit_code, "stdout", repr(r2.stdout))
except Exception as exc:
    print("FAIL", exc)
finally:
    sb.kill()
