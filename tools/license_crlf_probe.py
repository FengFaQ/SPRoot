#!/usr/bin/env python3
"""诊断：LICENSES.md 记录的 sha256 与实际文件的差异是否**纯粹**来自 CRLF/LF 换行。

背景：Windows 工作区 `core.autocrlf=true`，checkout 时 LF→CRLF；而 LICENSES.md 里
记录的指纹是 Linux(CI) 上的 LF 字节流。于是本地跑 `quality/static/check_licenses.py`
必然报漂移，CI 却全绿——这是**检出格式差异，不是上游文件被改**。

本工具把每个声明文件的 sha256 分别按「原样」「CRLF→LF 归一化」两种口径比对，
从而把「换行差异」与「真实内容改动」区分开。

用法:
    python tools/license_crlf_probe.py
退出码：0 = 全部差异都能用换行解释（本地误报）；1 = 存在真实内容漂移。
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
