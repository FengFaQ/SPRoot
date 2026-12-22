#!/usr/bin/env python3
"""在 AndroidX / miuix 的 AAR / classes.jar 里查某个符号到底存不存在、在哪个包。

## 为什么需要它

本机禁止编译，所以「`Unresolved reference 'focusRestorer'` 是不是我写错了」这类问题
只能靠翻字节码回答——而且必须回答得准：少了它只能靠 CI 反复试，一次 8 分钟。

AAR 就是 zip，里面的 `classes.jar` 才是 class 集合。本脚本把二者都当 zip 逐层打开，
按类名 / 方法名 / 字符串常量搜索，并直接打印 `javap` 签名（如果指定 `--signature`）。

## 用法

    python tools/aar_api.py find focusRestorer
    python tools/aar_api.py find focusRestorer --lib foundation
    python tools/aar_api.py find okhttp --all            # 连非 androidx 的缓存也搜
    python tools/aar_api.py sig androidx.compose.foundation.FocusRestorerKt
    python tools/aar_api.py jars                          # 列出参与搜索的 jar

## 搜索范围

默认扫 `~/.gradle/caches/modules-2/files-2.1`（本机是 `D:\\dsh\\.111\\gradle-home\\…`）
与 `caches/9.9.3/transforms`（AAR 已被 AGP 解包成 jar 的位置）。`--lib` 用于按模块名过滤。
"""

from __future__ import annotations

import argparse
import io
import os
import subprocess
import sys
import zipfile
from pathlib import Path

GRADLE_HOME = Path(os.environ.get("GRADLE_USER_HOME", r"D:\dsh\.111\gradle-home"))
JDK_BIN = Path(r"D:\dsh\.111\toolchain\jdk\jdk-21.0.13.1+2\bin")
JAVAP = JDK_BIN / "javap.exe"

SEARCH_ROOTS = [
    GRADLE_HOME / "caches" / "modules-2" / "files-2.1",
    GRADLE_HOME / "caches" / "9.9.3" / "transforms",
    GRADLE_HOME / "caches" / "8.13" / "transforms",
]


def iter_archives(lib_filter: str | None):
    """产出 (路径, 可读 zip 对象工厂)。AAR 里的 classes.jar 也算一个。"""
    for root in SEARCH_ROOTS:
        if not root.is_dir():
            continue
        for p in root.rglob("*"):
            if not p.is_file():
                continue
            if lib_filter and lib_filter.lower() not in str(p).lower():
                continue
            if p.suffix.lower() == ".jar":
                yield p, lambda q=p: zipfile.ZipFile(q)
            elif p.suffix.lower() == ".aar":
                yield p, lambda q=p: zipfile.ZipFile(io.BytesIO(_read_member(q, "classes.jar")))


_MEMBER_CACHE: dict[Path, bytes] = {}


def _read_member(aar: Path, name: str) -> bytes:
    if aar in _MEMBER_CACHE:
        return _MEMBER_CACHE[aar]
    with zipfile.ZipFile(aar) as z:
        try:
            data = z.read(name)
        except KeyError:
            data = b""
    _MEMBER_CACHE[aar] = data
    return data


def _classes_in(archive: Path, opener) -> list[str]:
    """返回该 archive 里的候选类名（把 AAR 的内层 classes.jar 展开）。"""
    names: list[str] = []
    if archive.suffix.lower() == ".aar":
        blob = _read_member(archive, "classes.jar")
        if not blob:
            return names
        with zipfile.ZipFile(io.BytesIO(blob)) as z:
            names.extend(n for n in z.namelist() if n.endswith(".class"))
    else:
        try:
            with opener() as z:
                names.extend(n for n in z.namelist() if n.endswith(".class"))
        except zipfile.BadZipFile:
            pass
    return names


def _classpath(archive: Path) -> str:
    """javap 用的 classpath：jar 直接用，aar 用解包出的临时 classes.jar。"""
    if archive.suffix.lower() == ".jar":
        return str(archive)
    cached = archive.with_suffix(".classes.jar")
    if not cached.exists():
        data = _read_member(archive, "classes.jar")
        if not data:
            return ""
        cached.write_bytes(data)
    return str(cached)


def cmd_jars(args) -> int:
    n = 0
    for p, _ in iter_archives(args.lib):
        print(p)
        n += 1
    print(f"\n共 {n} 个 archive")
    return 0


def cmd_find(args) -> int:
    needle = args.needle
    low = needle.lower()
    hits: list[tuple[Path, list[str]]] = []
    for archive, opener in iter_archives(args.lib):
        names = _classes_in(archive, opener)
        if not names:
            continue
        matched = [n for n in names if low in n.lower()]
        if matched:
            hits.append((archive, matched))
        elif args.deep:
            # 深搜：连类内部的字符串常量也比（找方法名/属性名很有用）
            blob = _read_member(archive, "classes.jar") if archive.suffix.lower() == ".aar" else None
            data = blob if blob is not None else archive.read_bytes()
            if needle.encode() in data:
                hits.append((archive, ["<出现在字节流中，类名未命中>"]))

    if not hits:
        print(f"没找到「{needle}」——多半真的不存在（或在 --lib 过滤掉的库里）")
        return 1

    print(f"在 {len(hits)} 个 archive 里命中「{needle}」：\n")
    for archive, names in hits:
        print(f"{archive}")
        for n in names[: args.max or len(names)]:
            cls = n[:-len(".class")].replace("/", ".") if n.endswith(".class") else n
            print(f"    {cls}")
        print()
    return 0


def cmd_sig(args) -> int:
    """打印某类（或某包所有类）的 javap 公开签名。"""
    for archive, opener in iter_archives(args.lib):
        names = _classes_in(archive, opener)
        if not names:
            continue
        target = args.name
        matched = [
            n for n in names
            if n.endswith(".class") and (
                n[:-len(".class")].replace("/", ".") == target
                or (args.prefix and n[:-len(".class")].replace("/", ".").startswith(target))
            )
        ]
        if not matched:
            continue
        cp = _classpath(archive)
        if not cp:
            continue
        classes = [m[:-len(".class")].replace("/", ".") for m in matched]
        print(f"### {archive}")
        for cls in classes:
            print(f"\n--- {cls} ---")
            p = subprocess.run(
                [str(JAVAP), "-cp", cp, "-public", cls],
                capture_output=True, text=True, timeout=120,
            )
            print(p.stdout.strip() or p.stderr.strip())
        return 0
    print(f"没找到类 {args.name}")
    return 1


def main() -> int:
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)

    p = sub.add_parser("jars")
    p.add_argument("--lib", default=None)
    p.set_defaults(func=cmd_jars)

    p = sub.add_parser("find")
    p.add_argument("needle")
    p.add_argument("--lib", default=None, help="按路径子串过滤（如 foundation / miuix-glass）")
    p.add_argument("--deep", action="store_true", help="连字节流一起搜")
    p.add_argument("--max", type=int, default=None, help="每个 archive 最多列多少个")
    p.set_defaults(func=cmd_find)

    p = sub.add_parser("sig")
    p.add_argument("name")
    p.add_argument("--lib", default=None)
    p.add_argument("--prefix", action="store_true", help="按包前缀匹配所有类")
    p.set_defaults(func=cmd_sig)

    args = ap.parse_args()
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
