"""探测 AGS 可用沙箱模板并做最小代码执行验证。"""

from __future__ import annotations

import os
import sys

from dotenv import load_dotenv

load_dotenv()

os.environ["E2B_API_KEY"] = os.getenv("E2B_API_KEY", "")
os.environ["E2B_DOMAIN"] = os.getenv("E2B_DOMAIN", "ap-guangzhou.tencentags.com")

from e2b_code_interpreter import Sandbox  # noqa: E402


def try_template(template: str) -> bool:
    print(f"\n=== template={template!r} ===")
    try:
        sb = Sandbox.create(template=template, timeout=120)
        result = sb.run_code("print('hello', 1+1)")
        print("sandbox_id:", sb.sandbox_id)
        print("run_code:", result.text.strip())
        sb.kill()
        print("OK")
        return True
    except Exception as exc:
        print("FAIL:", type(exc).__name__, str(exc)[:400])
        return False


def main() -> int:
    print("E2B_DOMAIN =", os.environ.get("E2B_DOMAIN"))
    print("E2B_API_KEY prefix =", (os.environ.get("E2B_API_KEY") or "")[:8] + "...")

    candidates = [
        os.getenv("AGS_TEMPLATE", "crispix"),
        "code-interpreter-v1",
        "base",
    ]
    seen: set[str] = set()
    for tpl in candidates:
        if not tpl or tpl in seen:
            continue
        seen.add(tpl)
        if try_template(tpl):
            print(f"\n[PASS] usable template: {tpl}")
            return 0

    print("\n[FAIL] no template worked — check AGS console tool name / API key")
    return 1


if __name__ == "__main__":
    sys.exit(main())
