#!/usr/bin/env python3
"""从 miuix AAR 提取**真实参数名**，校验 SPRoot 的具名参数调用。

原理：miuix 是 Kotlin 库，每个 `XxxKt` 类的 `@Metadata` 注解里有一条
`C(Foo)N(a,b,c,...)` 字符串，`N(...)` 里的就是该 composable 的形参名。
这是 Kotlin 编译器为支持具名参数/默认值写入的，比 javap 的字节码签名可靠得多
（字节码只有类型、丢了名字）。

用法:
    python tools/miuix_params.py --extract          # 重建参数名缓存
    python tools/miuix_params.py                     # 校验 SPRoot 全部调用
    python tools/miuix_params.py --fn GlassTopAppBar # 查单个函数真实参数

同名重载（如 `GlassTextField` 的 state 版与 value 版）会保存**全部**变体，
校验时只要具名参数能完整落进任意一个变体就算合法。
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

import ktlib as K

CACHE = K.repo_root() / "tools" / ".miuix_params.json"
JAVAP = Path(r"D:\dsh\.111\toolchain\jdk\jdk-21.0.13.1+2\bin\javap.exe")
GRADLE_HOME = Path(r"D:\dsh\.111\gradle-home")

# C(Name)N(...) —— Kotlin metadata 里的函数签名表
N_RE = re.compile(r"\bC\((\w+)\)N\(([^)]*)\)")
CALL_RE = re.compile(r"\b(\w+)\s*\(")
NAME_RE = re.compile(r"[A-Za-z_]\w*")


def find_jars() -> list[Path]:
    return sorted(GRADLE_HOME.glob("caches/9.9.3/transforms/*/transformed/miuix-*/jars/classes.jar"))


def extract_from_jar(jar: Path) -> dict[str, list[list[str]]]:
    classes = subprocess.run(
        [str(JAVAP.parent / "jar.exe"), "tf", str(jar)],
        capture_output=True, text=True, check=True,
    ).stdout.splitlines()
    kt_classes = [
        c[:-6].replace("/", ".")
        for c in classes
        if c.endswith("Kt.class") and "$" not in c
    ]
    if not kt_classes:
        return {}
    out = subprocess.run(
        [str(JAVAP), "-v", "-p", "-cp", str(jar), *kt_classes],
        capture_output=True, text=True, errors="replace", check=True,
    ).stdout
    found: dict[str, list[list[str]]] = {}
    seen: dict[str, set[tuple[str, ...]]] = {}
    for m in N_RE.finditer(out):
        fn = m.group(1)
        params = []
        for p in m.group(2).split(","):
            p = p.strip()
            if not p:
                continue
            # Kotlin metadata 写作 `name:type`，取冒号前的名字
            name = p.split(":", 1)[0].strip()
            if name:
                params.append(name)
        if not params:
            continue
        key = tuple(params)
        bucket = seen.setdefault(fn, set())
        if key in bucket:
            continue
        bucket.add(key)
        found.setdefault(fn, []).append(params)
    return found


def build_cache() -> dict[str, list[list[str]]]:
    merged: dict[str, list[list[str]]] = {}
    jars = find_jars()
    print(f"扫描 {len(jars)} 个 miuix classes.jar")
    for jar in jars:
        for fn, variants in extract_from_jar(jar).items():
            bucket = merged.setdefault(fn, [])
            existing = {tuple(v) for v in bucket}
            for v in variants:
                if tuple(v) not in existing:
                    bucket.append(v)
                    existing.add(tuple(v))
    CACHE.write_text(json.dumps(merged, ensure_ascii=False, indent=0, sort_keys=True), encoding="utf-8")
    total = sum(len(v) for v in merged.values())
    print(f"提取 {len(merged)} 个 composable（{total} 个重载签名）-> {CACHE}")
    return merged


def load_cache() -> dict[str, list[list[str]]]:
    if not CACHE.exists():
        return build_cache()
    raw = json.loads(CACHE.read_text(encoding="utf-8"))
    out: dict[str, list[list[str]]] = {}
    for fn, value in raw.items():
        # 兼容旧缓存（单签名列表）
        if value and isinstance(value[0], str):
            out[fn] = [list(value)]
        else:
            out[fn] = [list(v) for v in value]
    return out


def call_sites(files: list[Path], fn: str):
    for f in files:
        src = K.read_text(f)
        for m in CALL_RE.finditer(src):
            if m.group(1) != fn:
                continue
            i, depth, j = m.end(), 1, m.end()
            while j < len(src) and depth:
                c = src[j]
                if c == "(":
                    depth += 1
                elif c == ")":
                    depth -= 1
                elif c in "\"'":
                    q = c
                    j += 1
                    while j < len(src) and src[j] != q:
                        if src[j] == "\\":
                            j += 1
                        j += 1
                j += 1
            line = src[: m.start()].count("\n") + 1
            yield K.rel(f), line, src[i : j - 1]


def top_level_names(body: str) -> list[str]:
    names: list[str] = []
    depth, k, n = 0, 0, len(body)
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
            rest = body[m.end() :].lstrip()
            if rest.startswith("=") and not rest.startswith("=="):
                names.append(m.group(0))
            k = m.end()
            continue
        k += 1
    return names


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--extract", action="store_true")
    ap.add_argument("--fn", default=None)
    args = ap.parse_args()

    if args.extract:
        build_cache()
        return 0

    params = load_cache()
    if args.fn:
        variants = params.get(args.fn)
        if not variants:
            print(f"{args.fn}: 未找到")
        else:
            for i, v in enumerate(variants, 1):
                print(f"{args.fn} [变体 {i}/{len(variants)}]: {', '.join(v)}")
        return 0

    files = sorted(K.SRC_ROOT.rglob("*.kt"))
    local = set()
    for f in files:
        local |= K.declared_symbols(K.read_text(f))

    bad: list[str] = []
    checked = 0
    for fn in sorted({m.group(1) for f in files for m in CALL_RE.finditer(K.read_text(f))}):
        variants = params.get(fn)
        if not variants or fn in local:
            continue
        # 只要具名参数能完整落进任意一个重载变体，就认为合法（Kotlin 的重载解析由编译器做）
        allowed_sets = [set(v) for v in variants]
        hint = " / ".join(", ".join(v[:6]) for v in variants[:2])
        for path, line, body in call_sites(files, fn):
            used = top_level_names(body)
            checked += 1
            for u in used:
                if not any(u in allowed for allowed in allowed_sets):
                    bad.append(f"{path}:{line}: `{fn}` 无参数 `{u}`（合法: {hint}…）")
    print(f"校验 {checked} 个调用点，覆盖 {len(params)} 个 miuix composable")
    return K.report("非法的具名参数", bad)


if __name__ == "__main__":
    sys.exit(main())
