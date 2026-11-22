"""对比 AGS 域名 vs 标准 E2B 云能否创建沙箱。"""

from __future__ import annotations

import os
import sys

from dotenv import load_dotenv

load_dotenv()
api_key = os.getenv("E2B_API_KEY", "")
print("API_KEY prefix:", api_key[:12] + "...")


def try_ags():
    os.environ["E2B_API_KEY"] = api_key
    os.environ["E2B_DOMAIN"] = os.getenv("E2B_DOMAIN", "ap-guangzhou.tencentags.com")
    from e2b_code_interpreter import Sandbox

    tpl = os.getenv("AGS_TEMPLATE", "crispix")
    print(f"\n[AGS] domain={os.environ['E2B_DOMAIN']} template={tpl}")
    try:
        sb = Sandbox.create(template=tpl, timeout=60)
        print("OK sandbox_id=", sb.sandbox_id)
        sb.kill()
        return True
    except Exception as e:
        print("FAIL:", e)
        return False


def try_standard_e2b():
    os.environ["E2B_API_KEY"] = api_key
    os.environ.pop("E2B_DOMAIN", None)
    from e2b import Sandbox

    print("\n[Standard E2B] no E2B_DOMAIN, template=base")
    try:
        sb = Sandbox.create(template="base", timeout=60)
        print("OK sandbox_id=", sb.sandbox_id)
        sb.kill()
        return True
    except Exception as e:
        print("FAIL:", e)
        return False


if __name__ == "__main__":
    a = try_ags()
    s = try_standard_e2b()
    sys.exit(0 if (a or s) else 1)
