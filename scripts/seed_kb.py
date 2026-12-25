"""一键导入种子知识库文档（deploy/seed_kb/*.md → 后端 /api/kb/documents）。

用途：全新部署时知识库为空，AI 助手会按设计大量拒答；导入 6 篇常见 IT 运维 SOP 后即可演示
多智能体检索、引用来源与评测集。脚本幂等：同名文档重复上传为覆盖更新（版本号 +1）。

运行：agent/.venv/Scripts/python.exe scripts/seed_kb.py
可选环境变量：BASE_URL（默认 http://127.0.0.1:8080）、ADMIN_USER / ADMIN_PASSWORD（默认 admin/admin123）
"""
import os
import sys
from pathlib import Path

import httpx

BASE = os.getenv("BASE_URL", "http://127.0.0.1:8080").rstrip("/")
ADMIN_USER = os.getenv("ADMIN_USER", "admin")
ADMIN_PASSWORD = os.getenv("ADMIN_PASSWORD", "admin123")
SEED_DIR = Path(__file__).resolve().parent.parent / "deploy" / "seed_kb"

# 文件名 → 知识库分类（与工单 AI 分类保持一致，便于按分类检索）
CATEGORY_MAP = {
    "vpn-troubleshooting.md": "网络/VPN",
    "email-troubleshooting.md": "邮箱/OA",
    "account-permission.md": "账号权限",
    "printer-hardware.md": "硬件设备",
    "database-connect.md": "数据库",
    "software-install.md": "软件应用",
}


def login(client: httpx.Client) -> str:
    resp = client.post("/api/auth/login", json={"username": ADMIN_USER, "password": ADMIN_PASSWORD})
    resp.raise_for_status()
    body = resp.json()
    if body.get("code") != 0:
        raise RuntimeError(f"管理员登录失败: {body.get('message')}")
    return body["data"]["token"]


def main() -> int:
    files = sorted(SEED_DIR.glob("*.md"))
    if not files:
        print(f"[ERROR] 未找到种子文档目录或目录为空: {SEED_DIR}")
        return 1
    client = httpx.Client(base_url=BASE, timeout=120)
    try:
        token = login(client)
    except Exception as e:  # noqa: BLE001
        print(f"[ERROR] 登录失败（后端是否已启动？）: {e}")
        return 1
    headers = {"Authorization": f"Bearer {token}"}
    ok, failed = 0, 0
    for path in files:
        category = CATEGORY_MAP.get(path.name, "其他")
        try:
            with path.open("rb") as f:
                resp = client.post(
                    "/api/kb/documents",
                    headers=headers,
                    files={"file": (path.name, f.read(), "text/markdown")},
                    data={"category": category},
                )
            body = resp.json()
            if resp.status_code == 200 and body.get("code") == 0:
                data = body.get("data") or {}
                ok += 1
                print(f"  [OK] {path.name} -> 分类={category}, 切片={data.get('chunks')}, 版本={data.get('version')}")
            else:
                failed += 1
                print(f"  [FAIL] {path.name}: HTTP {resp.status_code} {body.get('message')}")
        except Exception as e:  # noqa: BLE001
            failed += 1
            print(f"  [FAIL] {path.name}: {e}")
    print(f"\n种子知识导入完成：成功 {ok} 篇，失败 {failed} 篇")
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
