#!/usr/bin/env python3
"""KSU ↔ SPRoot 具名参数对照。

KSU manager 与 SPRoot 使用完全相同的 miuix 版本（0.9.5-rc05），
所以「KSU 里出现过的具名参数」= 「一定能编译的具名参数」。
本脚本把两侧对同一个 composable 的具名参数集合求出，报出 SPRoot 独有项，
这些就是最可能的编译错误来源（参数名拼错 / 用了不存在的参数）。

用法:
    python tools/kt_api_args.py                      # 全部对照
    python tools/kt_api_args.py --fn GlassTopAppBar  # 只看单个函数
    python tools/kt_api_args.py --min-ksu 3          # 只看 KSU 用了 >=3 次的函数
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

import ktlib as K

KSU_UI = Path(r"D:\dsh\KernelSU\manager\app\src\main\java\me\weishu\kernelsu\ui")
CALL_RE = re.compile(r"\b(\w+)\s*\(")


def call_args(src: str, fn: str) -> list[set[str]]:
    """返回某文件内所有 `fn(...)` 调用的具名参数集合。"""
    out: list[set[str]] = []
    for m in CALL_RE.finditer(src):
        if m.group(1) != fn:
            continue
        i = m.end()
        depth, j = 1, i
        while j < len(src) and depth:
            c = src[j]
            if c == "(":
                depth += 1
            elif c == ")":
                depth -= 1
            elif c in '"':
                # 跳过字符串字面量，避免括号误判
                q = c
                j += 1
                while j < len(src) and src[j] != q:
                    if src[j] == "\\":
                        j += 1
                    j += 1
            j += 1
        body = src[i : j - 1]
        out.append(named_args_at_top_level(body))
    return out


NAME_RE = re.compile(r"[A-Za-z_]\w*")


def named_args_at_top_level(body: str) -> set[str]:
    """逐字符扫描，只取最外层括号深度上的 `name =` 具名参数。"""
    names: set[str] = set()
    depth = 0
    k = 0
    n = len(body)
    while k < n:
        c = body[k]
        if c in "([{":
            depth += 1
            k += 1
            continue
        if c in ")]}":
            depth -= 1
            k += 1
            continue
        if c in "\"'":
            q = c
            k += 1
            while k < n and body[k] != q:
                if body[k] == "\\":
                    k += 1
                k += 1
            k += 1
            continue
        m = NAME_RE.match(body, k)
        if m and depth == 0:
            after = body[m.end() :]
            stripped = after.lstrip()
            if stripped.startswith("=") and not stripped.startswith("=="):
                names.add(m.group(0))
            k = m.end()
            continue
        k += 1
    return names


def collect(files: list[Path]) -> dict[str, set[str]]:
    agg: dict[str, set[str]] = {}
    for f in files:
        src = K.read_text(f)
        for fn in set(CALL_RE.findall(src)):
            for args in call_args(src, fn):
                if args:
                    agg.setdefault(fn, set()).update(args)
    return agg


def local_names(files: list[Path]) -> set[str]:
    """本仓库自己声明的 composable 名字，这些不参与 miuix 参数对照。"""
    names: set[str] = set()
    for f in files:
        names |= K.declared_symbols(K.read_text(f))
    return names


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--fn", default=None)
    ap.add_argument("--min-ksu", type=int, default=1)
    args = ap.parse_args()

    spr_files = sorted(K.SRC_ROOT.rglob("*.kt"))
    ksu = collect(sorted(KSU_UI.rglob("*.kt")))
    spr = collect(spr_files)
    local = local_names(spr_files)

    rows: list[str] = []
    for fn in sorted(spr):
        if args.fn and fn != args.fn:
            continue
        if fn in local:
            continue  # SPRoot 自造函数，参数由自己定义
        k = ksu.get(fn, set())
        if len(k) < args.min_ksu:
            continue
        extra = spr[fn] - k
        if extra:
            rows.append(f"{fn}: SPRoot 多出 {sorted(extra)}  | KSU 用过 {sorted(k)}")
    return K.report("SPRoot 独有具名参数（最可能编译失败）", rows)


if __name__ == "__main__":
    sys.exit(main())
