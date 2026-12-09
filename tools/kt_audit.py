#!/usr/bin/env python3
"""Kotlin 静态自检（本机禁编译，只能靠静态核对）。

检查三类问题，全部是「一改就编译不过」的硬错误：
  1. forbidden —— 引用了本地缓存缺失 / 已废弃的符号（material3、extended 图标、已删文件）。
  2. import   —— `import com.sproot.manager...` 指向的顶层符号在目标包内不存在。
  3. icon     —— `MiuixIcons.Symbol.Xxx` 在 miuix 0.9.5-rc05 中不存在。

用法:
    python tools/kt_audit.py                 # 全部检查
    python tools/kt_audit.py --only import   # 只查 import
    python tools/kt_audit.py --verbose        # 打印 WARN 级提示
"""

from __future__ import annotations

import argparse
import re
import sys

import ktlib as K

PKG_RE = re.compile(r"^package\s+([\w.]+)", re.MULTILINE)
IMPORT_RE = re.compile(r"^import\s+([\w.]+)(?:\s+as\s+(\w+))?", re.MULTILINE)
ICON_RE = re.compile(r"MiuixIcons\.Symbol\.(\w+)")


def build_index(files: list[K.Path]) -> dict[str, set[str]]:
    """package -> 该包内声明的顶层符号集合。"""
    index: dict[str, set[str]] = {}
    for f in files:
        src = K.read_text(f)
        m = PKG_RE.search(src)
        if not m:
            continue
        pkg = m.group(1)
        index.setdefault(pkg, set()).update(K.declared_symbols(src))
    return index


def check_forbidden(files: list[K.Path]) -> list[str]:
    bad: list[str] = []
    for f in files:
        src = K.read_text(f)
        declared = K.declared_symbols(src)
        for needle, why in K.FORBIDDEN_SYMBOLS.items():
            base = needle.rstrip("(").rsplit(".", 1)[-1]
            for i, line in enumerate(src.splitlines(), start=1):
                stripped = line.lstrip()
                if stripped.startswith(("*", "//")):
                    continue
                if needle not in line:
                    continue
                # 本文件里的定义不算引用
                if base in declared and re.match(rf"\s*(?:@\w+[^\n]*\n\s*)*(?:private |internal |public )?fun\s+{base}\b", line):
                    continue
                bad.append(f"{K.rel(f)}:{i}: 禁用 `{needle}` —— {why}")
    return bad


def check_imports(files: list[K.Path], index: dict[str, set[str]]) -> list[str]:
    bad: list[str] = []
    prefix = "com.sproot.manager."
    for f in files:
        src = K.read_text(f)
        for m in IMPORT_RE.finditer(src):
            full = m.group(1)
            if not full.startswith(prefix):
                continue
            pkg, _, name = full.rpartition(".")
            if name in K.GENERATED_SYMBOLS:
                continue
            if pkg in index:
                if name not in index[pkg]:
                    bad.append(f"{K.rel(f)}: 无法解析 `import {full}`（包存在但缺少符号 `{name}`）")
            elif name != "*" and name[0].isupper():
                # 可能是 package.name 形式（上层包里的类），尝试父包
                parent, _, cls = pkg.rpartition(".")
                if not (parent in index and cls in index[parent]):
                    bad.append(f"{K.rel(f)}: 无法解析 `import {full}`（包 `{pkg}` 不存在）")
    return bad


def check_icons(files: list[K.Path], known: set[str]) -> list[str]:
    if not known:
        return [f"跳过：{K.MIIX_API} 不存在，无法校验图标名"]
    bad: list[str] = []
    for f in files:
        src = K.read_text(f)
        used = set(ICON_RE.findall(src))
        for name in sorted(used):
            if name not in known:
                bad.append(f"{K.rel(f)}: 图标 `MiuixIcons.Symbol.{name}` 不存在")
        # symbol import 与使用必须配对
        imported = {s.rsplit(".", 1)[-1] for s in K.import_symbols(src)
                    if ".icon.symbol." in s}
        for name in sorted(used - imported):
            bad.append(f"{K.rel(f)}: 用了 `Symbol.{name}` 但缺少 `import ...icon.symbol.{name}`")
    return bad


def check_warns(files: list[K.Path]) -> list[str]:
    out: list[str] = []
    for f in files:
        src = K.read_text(f)
        for needle, why in K.WARN_SYMBOLS.items():
            for i, line in enumerate(src.splitlines(), start=1):
                if line.lstrip().startswith(("*", "//")):
                    continue
                if needle in line:
                    out.append(f"{K.rel(f)}:{i}: `{needle}` —— {why}")
    return out


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", choices=["forbidden", "import", "icon"], default=None)
    ap.add_argument("--verbose", action="store_true")
    args = ap.parse_args()

    files = K.kotlin_files()
    index = build_index(files)
    print(f"扫描 {len(files)} 个 Kotlin 文件，{len(index)} 个包")

    rc = 0
    if args.only in (None, "forbidden"):
        rc |= K.report("forbidden symbols", check_forbidden(files))
    if args.only in (None, "import"):
        rc |= K.report("project imports", check_imports(files, index))
    if args.only in (None, "icon"):
        rc |= K.report("miuix symbol icons", check_icons(files, K.miuix_symbol_icons()))
    if args.verbose and args.only is None:
        K.report("warnings (不阻断)", check_warns(files))
    return rc


if __name__ == "__main__":
    sys.exit(main())
