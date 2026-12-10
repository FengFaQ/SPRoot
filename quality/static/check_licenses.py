#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""许可标注漂移防护（LIC-DRIFT）。

单一事实源 = ``LICENSES.md`` §2.1 表格里的 sha256 指纹。
本脚本断言：

  1. 仓库根存在 ``LICENSE``（AGPL-3.0 全文）、``LICENSES.md``、``NOTICE``；
  2. ``LICENSES.md`` 声明的每个上游文件确实存在，且 **sha256 与文档记录一致**；
     比对同时接受「原始字节」与「CRLF→LF 归一化字节」两种口径 —— 文档里的指纹来自
     git blob（LF），Windows 检出（``core.autocrlf=true``、本仓无 ``.gitattributes``）
     会把工作区换成 CRLF，若只比原始字节则本地永远 15 个假红而 CI 全绿。
     归一化只在**纯换行差异**时放行；内容真改了两份摘要都不匹配，仍然失败。
  3. ``LICENSES.md`` 中包含「保留所有权利 / All Rights Reserved」与
     「AGPL-3.0 不适用于该部分」的明确表述；
  4. ``NOTICE`` 中包含 magiskboot 的 GPL-3.0 声明与 SKRoot 上游声明。

为什么需要它：`engine/src` 里 15 个 patch 文件是从 SKRoot 上游逐字节拷贝而来的
proprietary 内容。一旦有人改动其中任何一字节，`LICENSES.md` 的「完全相同」标注
就变成错误陈述（法律风险），必须强制人工复核并更新文档。故本脚本让 CI 在漂移时失败。

用法::

    python3 quality/static/check_licenses.py [--repo-root .] [--json]

退出码：0 = 全部通过；1 = 存在漂移或缺失。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path

# LICENSES.md 表格行格式，两种都识别：
#   §2.1: | 1 | `engine/src/patch_base.cpp` | 7,485 | `sha256...` | 完全相同 |
#   §2.2: | `engine/src/patch_base.cpp` | 9,489 | `sha256...` | 上游对应（7,485） | **改造衍生**... |
# 差异仅在首列有无序号，其余（path/size/sha 三元组）一致。
ROW_RE = re.compile(
    r"^\|\s*(?:\d+\s*\|)?\s*`(?P<path>[^`]+)`\s*\|\s*(?P<size>[\d,]+)\s*\|\s*`(?P<sha>[0-9a-f]{64})`\s*\|",
    re.MULTILINE,
)

# 每组为「同义词候选」，命中任意一个即可（大小写不敏感）
REQUIRED_GROUPS_LICENSES = [
    ["保留所有权利", "all rights reserved"],
    ["AGPL-3.0"],
    ["SKRoot"],
]
REQUIRED_GROUPS_NOTICE = [
    ["magiskboot"],
    ["GPL-3.0"],
    ["SKRoot"],
    ["保留所有权利", "all rights reserved"],
]


def digests_of(path: Path) -> tuple[tuple[str, int], tuple[str, int]]:
    """返回 (原始字节, LF 归一化字节) 的 (sha256, size) 两份指纹。

    为什么需要两份：``LICENSES.md`` 记录的指纹来自 **git blob**，而 git 以 LF 存文本。
    Windows 检出环境 ``core.autocrlf=true`` 会把工作区换成 CRLF（本仓无 ``.gitattributes``
    强制），于是直接按原始字节算 sha256 得到的是另一份摘要 —— 15 个上游文件全部假红
    （2026-12-10 实测：``patch_do_execve.h`` 工作区 1152 B / blob 1119 B）。
    这里同时算 CRLF→LF 归一化后的指纹，两者任一命中即视为一致：CI（Linux/LF）走原始字节，
    Windows 检出走归一化字节，判定结果与平台无关；真的改了内容则两份都不匹配，仍然变红。
    文件都很小（最大 138 KB），整读比流式更安全（分块边界可能把 CRLF 拆开）。
    """
    raw = path.read_bytes()
    normalized = raw.replace(b"\r\n", b"\n")
    return (
        (hashlib.sha256(raw).hexdigest(), len(raw)),
        (hashlib.sha256(normalized).hexdigest(), len(normalized)),
    )


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo-root", default=".", help="仓库根目录")
    ap.add_argument("--json", action="store_true", help="以 JSON 输出结果")
    args = ap.parse_args()

    root = Path(args.repo_root).resolve()
    checks: list[dict] = []

    def check(name: str, ok: bool, detail: str) -> None:
        checks.append({"name": name, "ok": ok, "detail": detail})

    # ---- 1. 必需文件存在 ----
    for name in ("LICENSE", "LICENSES.md", "NOTICE"):
        p = root / name
        check(f"file:{name}", p.is_file(), str(p) if p.is_file() else f"缺失: {p}")

    lic_path = root / "LICENSES.md"
    if not lic_path.is_file():
        return emit(checks, args.json)

    lic_text = lic_path.read_text(encoding="utf-8", errors="replace")

    # ---- 2. 许可性质表述 ----
    low_lic = lic_text.lower()
    for group in REQUIRED_GROUPS_LICENSES:
        hit = next((p for p in group if p.lower() in low_lic), None)
        check(
            f"licenses-phrase:{group[0]}",
            hit is not None,
            f"LICENSES.md 需包含「{'|'.join(group)}」之一"
            + (f"（命中「{hit}」）" if hit else ""),
        )

    notice_path = root / "NOTICE"
    notice_text = notice_path.read_text(encoding="utf-8", errors="replace") if notice_path.is_file() else ""
    low_notice = notice_text.lower()
    for group in REQUIRED_GROUPS_NOTICE:
        hit = next((p for p in group if p.lower() in low_notice), None)
        check(
            f"notice-phrase:{group[0]}",
            hit is not None,
            f"NOTICE 需包含「{'|'.join(group)}」之一"
            + (f"（命中「{hit}」）" if hit else ""),
        )

    # ---- 3. 上游文件 sha256 指纹一致性（核心） ----
    rows = list(ROW_RE.finditer(lic_text))
    # 语义：上游同名文件总数 ≥15，且**每一个都必须被声明**——不管它在 §2.1（逐字节相同）
    # 还是 §2.2（改造衍生）。原版只统计 §2.1 行数，当文件从 §2.1 移入 §2.2 时会假红
    # （2026-11-12：patch_base.cpp / patch_kernel_root.h 因边界守卫修复移入 §2.2）。
    # 现改为：按 15 个已知上游文件名逐一断言"在表格中被声明且 sha256/size 与实文件一致"。
    UPSTREAM_FILES = [
        "engine/src/patch_base.cpp", "engine/src/patch_base.h",
        "engine/src/patch_do_execve.cpp", "engine/src/patch_do_execve.h",
        "engine/src/patch_avc_denied.cpp", "engine/src/patch_avc_denied.h",
        "engine/src/patch_audit_log_start.cpp", "engine/src/patch_audit_log_start.h",
        "engine/src/patch_current_avc_check.cpp", "engine/src/patch_current_avc_check.h",
        "engine/src/patch_filldir64.cpp", "engine/src/patch_filldir64.h",
        "engine/src/patch_compat_filldir.cpp", "engine/src/patch_compat_filldir.h",
        "engine/src/patch_kernel_root.h",
    ]
    declared_paths = {m.group("path") for m in rows}
    missing = [f for f in UPSTREAM_FILES if f not in declared_paths]
    check(
        "licenses:upstream-table",
        len(missing) == 0 and len(rows) >= 15,
        f"15 个上游文件必须全部在 LICENSES.md 表格中声明（§2.1 或 §2.2 均可），"
        f"实际解析到 {len(rows)} 行；缺失: {missing or '无'}",
    )

    for m in rows:
        rel = m.group("path")
        expected = m.group("sha")
        size_doc = m.group("size")
        target = root / rel
        if not target.is_file():
            check(f"upstream-file:{rel}", False, f"文件缺失: {target}")
            continue
        (raw_sha, raw_size), (lf_sha, lf_size) = digests_of(target)
        # 两种字节流任一命中即可：CI（LF 检出）命中 raw，Windows（CRLF 检出）命中归一化。
        # 归一化只在**仅差换行**时救命；内容真变了两份都不匹配 → 仍然红。
        if raw_sha == expected:
            actual_size = raw_size
            matched_form = ""
        elif lf_sha == expected:
            actual_size = lf_size
            matched_form = "（按 LF 归一化后命中：本机 core.autocrlf 把工作区换成了 CRLF）"
        else:
            actual_size = raw_size
            matched_form = ""
        ok = raw_sha == expected or lf_sha == expected
        detail = (
            f"sha256 一致（{actual_size} B）{matched_form}"
            if ok
            else f"sha256 漂移: 文档={expected[:16]}… 实际={raw_sha[:16]}… "
            f"LF归一化={lf_sha[:16]}… "
            f"→ 上游文件已被修改，必须复核 LICENSES.md 标注并更新该行"
        )
        check(f"upstream-sha:{rel}", ok, detail)
        if size_doc:
            doc_size = int(size_doc.replace(",", ""))
            # size 同样两个口径：LF 检出比 raw，Windows CRLF 检出比归一化后长度
            size_ok = doc_size == raw_size or doc_size == lf_size
            check(
                f"upstream-size:{rel}",
                size_ok,
                f"文档记录 {doc_size} B / 实际 {raw_size} B"
                + (f"（LF 归一化 {lf_size} B）" if lf_size != raw_size else ""),
            )

    return emit(checks, args.json)


def emit(checks: list[dict], as_json: bool) -> int:
    failed = [c for c in checks if not c["ok"]]
    if as_json:
        print(json.dumps({"ok": not failed, "checks": checks}, ensure_ascii=False, indent=2))
    else:
        for c in checks:
            print(f"[{'PASS' if c['ok'] else 'FAIL'}] {c['name']}: {c['detail']}")
        print()
        print(f"RESULT: {'ALL PASS' if not failed else f'{len(failed)} FAILED'}")
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())
