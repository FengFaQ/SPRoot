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


# ---------------------------------------------------------------------------
# 自检：在临时目录造完整夹具，用负样本证明「内容真改了」仍然变红、
# 而「只差换行」必须放行（否则 Windows 检出永远假红，等于门禁失效）。
# ---------------------------------------------------------------------------

FIXTURE_UPSTREAM = [
    "engine/src/patch_base.cpp", "engine/src/patch_base.h",
    "engine/src/patch_do_execve.cpp", "engine/src/patch_do_execve.h",
    "engine/src/patch_avc_denied.cpp", "engine/src/patch_avc_denied.h",
    "engine/src/patch_audit_log_start.cpp", "engine/src/patch_audit_log_start.h",
    "engine/src/patch_current_avc_check.cpp", "engine/src/patch_current_avc_check.h",
    "engine/src/patch_filldir64.cpp", "engine/src/patch_filldir64.h",
    "engine/src/patch_compat_filldir.cpp", "engine/src/patch_compat_filldir.h",
    "engine/src/patch_kernel_root.h",
]

FIXTURE_LICENSE = "GNU AFFERO GENERAL PUBLIC LICENSE\nVersion 3\n" + ("x" * 20000) + "\n"
FIXTURE_LICENSES_BODY = (
    "# 许可标注\n\n"
    "本文件所有上游内容保留所有权利。\n"
    "本项目自身以 AGPL-3.0 发布；引擎部分源自 SKRoot，AGPL-3.0 不适用于该部分。\n\n"
)
FIXTURE_NOTICE = (
    "本产品包含 magiskboot（GPL-3.0）。\n"
    "引擎部分源自 SKRoot，保留所有权利（All Rights Reserved）。\n"
)


def _fixture(tmp: Path, crlf: bool, tamper: str | None = None) -> Path:
    """造一个 15 个上游文件 + 三份许可文档的最小仓库。crlf=True 模拟 Windows 检出。"""
    root = tmp
    rows = []
    for rel in FIXTURE_UPSTREAM:
        body = f"// {rel}\nint patch_{rel.count('_')}(void) {{ return 1; }}\n"
        # ★ 文档记录的必须是**未篡改**的原始内容（= git blob 的形态）；
        #   否则夹具自己就把篡改写进了"期望值"，负样本永远绿（本自检抓到过这个 bug）。
        blob = body.encode()
        sha = hashlib.sha256(blob).hexdigest()
        rows.append(f"| {len(rows) + 1} | `{rel}` | {len(blob):,} | `{sha}` | 完全相同 |")
        if rel == tamper:
            body += "// 这一行是篡改：文档记录的指纹不再匹配\n"
        target = root / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        # 夹具按 LF 写（git blob 形态），再决定工作区是 LF 还是 CRLF
        payload = body.encode()
        if crlf:
            payload = payload.replace(b"\n", b"\r\n")
        target.write_bytes(payload)
    (root / "LICENSE").write_text(FIXTURE_LICENSE, encoding="utf-8")
    (root / "NOTICE").write_text(FIXTURE_NOTICE, encoding="utf-8")
    (root / "LICENSES.md").write_text(
        FIXTURE_LICENSES_BODY + "\n| # | 文件 | 字节 | sha256 | 关系 |\n|---|---|---|---|---|\n"
        + "\n".join(rows) + "\n",
        encoding="utf-8",
    )
    return root


def self_test() -> int:
    import tempfile

    problems: list[str] = []

    def run(root: Path) -> tuple[int, str]:
        # 直接调 main() 需要 argv，故用 subprocess 等价物：临时改 sys.argv 太脏，改用 argparse 手工构造
        argv_backup = sys.argv
        sys.argv = ["check_licenses.py", "--repo-root", str(root)]
        try:
            import io
            from contextlib import redirect_stdout

            buf = io.StringIO()
            with redirect_stdout(buf):
                code = main()
            return code, buf.getvalue()
        finally:
            sys.argv = argv_backup

    def expect(name: str, code: int, out: str, want_fail: bool, must_contain: str = "") -> None:
        got_fail = code != 0
        ok = got_fail == want_fail and (must_contain in out if must_contain else True)
        print(f"  {name:<52} exit={code:<3} 期望{'非0' if want_fail else '0'}  "
              f"{'OK' if ok else '**FAIL**'}")
        if not ok:
            problems.append(f"{name}: exit={code} 期望{'非0' if want_fail else '0'}"
                            f"{'；输出缺 ' + must_contain if must_contain and must_contain not in out else ''}")

    print("== check_licenses.py --self-test ==")
    with tempfile.TemporaryDirectory(prefix="lic-selftest-") as tmpdir:
        tmp = Path(tmpdir)

        # 1. 正样本：LF 工作区（= CI 的 Linux 检出）
        r = _fixture(tmp / "lf", crlf=False)
        code, out = run(r)
        expect("正样本：LF 检出、内容与文档一致", code, out, want_fail=False, must_contain="ALL PASS")

        # 2. 正样本：CRLF 工作区（= Windows + core.autocrlf=true）。
        #    这是本门禁曾经失效的场景：内容没变，只是换行形态不同，必须放行。
        r = _fixture(tmp / "crlf", crlf=True)
        code, out = run(r)
        expect("正样本：CRLF 检出、仅换行差异 → 必须放行", code, out,
               want_fail=False, must_contain="ALL PASS")

        # 3. 坏样本：真改了一个文件的内容（行数不变，字节不同）→ 必须红
        r = _fixture(tmp / "tamper", crlf=False, tamper="engine/src/patch_do_execve.h")
        code, out = run(r)
        expect("坏样本：内容被篡改 → 必须变红", code, out,
               want_fail=True, must_contain="upstream-sha:engine/src/patch_do_execve.h")

        # 4. 坏样本：CRLF 检出 + 内容真改了 → 归一化不能把真篡改洗白
        r = _fixture(tmp / "tamper-crlf", crlf=True, tamper="engine/src/patch_base.cpp")
        code, out = run(r)
        expect("坏样本：CRLF 检出 + 内容篡改 → 归一化不得洗白", code, out,
               want_fail=True, must_contain="upstream-sha:engine/src/patch_base.cpp")

        # 5. 坏样本：仓库根缺 LICENSE
        r = _fixture(tmp / "nolicense", crlf=False)
        (r / "LICENSE").unlink()
        code, out = run(r)
        expect("坏样本：缺 LICENSE → 必须变红", code, out,
               want_fail=True, must_contain="file:LICENSE")

    if problems:
        print()
        for p in problems:
            print(f"[FAIL] {p}")
        print()
        print(f"RESULT: SELF-TEST FAIL（{len(problems)} 个用例不符合预期）")
        return 1
    print()
    print("RESULT: SELF-TEST PASS（正样本绿、3 个坏样本各自在预期断言上变红）")
    return 0


if __name__ == "__main__":
    if "--self-test" in sys.argv:
        sys.exit(self_test())
    sys.exit(main())
