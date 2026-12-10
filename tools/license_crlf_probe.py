#!/usr/bin/env python3
"""诊断：LICENSES.md 记录的 sha256 与实际文件的差异是否**纯粹**来自 CRLF/LF 换行。

背景：Windows 工作区 `core.autocrlf=true`，checkout 时 LF→CRLF；而 LICENSES.md 里
记录的指纹是 Linux(CI) 上的 LF 字节流。本地跑 `quality/static/check_licenses.py`
曾经必定报漂移，CI 却全绿——那是**检出格式差异，不是上游文件被改**。

2026-12-10 起 `check_licenses.py` 自身已内置 LF 归一化比对（`digests_of`），
平台无关、也不再需要先跑本工具。保留它是为了在门禁**真的变红**时做归因：
逐文件列出「原样 / 归一化 / 文档」三份指纹，一眼区分「换行」与「内容改动」。

用法:
    python tools/license_crlf_probe.py
退出码：0 = 全部差异都能用换行解释；1 = 存在真实内容漂移（必须复核 LICENSES.md）。
"""

from __future__ import annotations

import hashlib
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ROW_RE = re.compile(
    r"^\|\s*(?:\d+\s*\|)?\s*`(?P<path>[^`]+)`\s*\|\s*(?P<size>[\d,]+)\s*\|\s*"
    r"`(?P<sha>[0-9a-f]{64})`\s*\|",
    re.MULTILINE,
)


def sha(b: bytes) -> str:
    return hashlib.sha256(b).hexdigest()


def main() -> int:
    lic = (ROOT / "LICENSES.md").read_text(encoding="utf-8")
    rows = list(ROW_RE.finditer(lic))
    raw_ok = norm_ok = 0
    real: list[tuple[str, str]] = []

    for m in rows:
        rel = m.group("path")
        want = m.group("sha")
        p = ROOT / rel
        if not p.is_file():
            real.append((rel, "文件缺失"))
            continue
        b = p.read_bytes()
        if sha(b) == want:
            raw_ok += 1
        elif sha(b.replace(b"\r\n", b"\n")) == want:
            norm_ok += 1
        else:
            real.append((rel, f"文档={want[:16]} 原样={sha(b)[:16]} "
                              f"归一化={sha(b.replace(b'\r\n', b'\n'))[:16]}"))

    print(f"表格行数 {len(rows)}：原样一致 {raw_ok}，仅换行差异 {norm_ok}，真实漂移 {len(real)}")
    for rel, why in real:
        print(f"  [真实漂移] {rel}: {why}")
    if real:
        print("-> 必须复核 LICENSES.md 并更新该行")
        return 1
    print("-> 全部差异可由 CRLF/LF 解释：本地（Windows 检出）误报，CI 上通过")
    return 0


if __name__ == "__main__":
    sys.exit(main())
