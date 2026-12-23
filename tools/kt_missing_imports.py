#!/usr/bin/env python3
"""缺失 import / 未解析标识符检查。

Kotlin 编译错误里最高频的一类是「Unresolved reference」——用了某个符号却没有 import。
本脚本做近似检查：

  对每个 Kotlin 文件，收集
    - 本文件 import 进来的名字
    - 本文件自己声明的顶层名字（含私有）
    - 同包内其它文件声明的名字（Kotlin 同包免 import）
    - Kotlin 语言关键字 / 标准库白名单
    - 从 miuix / androidx 等已知依赖里能解析的名字（通过全仓库 import 汇总反推）
  然后扫描源码里以大写字母开头、且后面紧跟 `(`/`.`/`{`/`<`/换行的标识符，
  若不在上述集合中，报告为「可疑未解析引用」。

用法:
    python tools/kt_missing_imports.py            # 全仓库
    python tools/kt_missing_imports.py --path ui  # 只查 ui 目录
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

import ktlib as K

PKG_RE = re.compile(r"^package\s+([\w.]+)", re.MULTILINE)
IMPORT_RE = re.compile(r"^import\s+([\w.]+)(?:\s+as\s+(\w+))?", re.MULTILINE)
IDENT_RE = re.compile(r"\b([A-Z][A-Za-z0-9_]*)\s*(?=[(<])")

ENUM_BODY_RE = re.compile(r"enum\s+class\s+\w+[^{]*\{([^}]*)\}", re.DOTALL)

KOTLIN_BUILTINS = {
    "Any", "Any?", "Array", "ArrayDeque", "Boolean", "BooleanArray", "Byte", "ByteArray",
    "Char", "CharArray", "CharSequence", "Comparable", "Double", "DoubleArray",
    "Enum", "Exception", "Float", "FloatArray", "IllegalArgumentException",
    "IllegalStateException", "Int", "IntArray", "Iterable", "List", "Long", "LongArray",
    "Map", "Math", "MutableList", "MutableMap", "MutableSet", "Nothing", "Number",
    "Objects", "Pair", "ProcessBuilder", "Result", "RuntimeException", "Sequence",
    "Set", "Short", "ShortArray", "String", "StringBuilder", "System", "Thread",
    "Throwable", "Triple",
    "Unit", "UInt", "ULong", "UShort", "UByte",
    "Composable", "Immutable", "Stable", "Preview", "Suppress", "Deprecated", "JvmStatic",
    "JvmField", "JvmOverloads", "JvmName", "Target", "Retention", "OptIn",
    "ReadOnlyComposable", "NonRestartableComposable", "DisposableEffect", "SideEffect",
    "TODO", "error",
    "MAX_VALUE", "MIN_VALUE", "POSITIVE_INFINITY", "NEGATIVE_INFINITY", "NAN",
}

SKIP_SHORT = re.compile(r"^[A-Z]{1,3}$")


def collect_context(files: list[Path]):
    pkg_decls: dict[str, set[str]] = {}
    global_names: set[str] = set()
    for f in files:
        src = K.read_text(f)
        m = PKG_RE.search(src)
        pkg = m.group(1) if m else ""
        decls = K.declared_symbols(src)
        pkg_decls.setdefault(pkg, set()).update(decls)
        for imp in IMPORT_RE.finditer(src):
            global_names.add(imp.group(2) or imp.group(1).rsplit(".", 1)[-1])
    return pkg_decls, global_names


def strip_noise(src: str) -> str:
    """去掉注释、字符串字面量与 enum 体，避免误报。"""
    src = re.sub(
        r"(enum\s+class\s+\w+[^{]*\{)(.*?)(;|\n\s*(?:fun|val|var|companion|@))",
        lambda m: m.group(1) + " " + m.group(3),
        src,
        flags=re.DOTALL,
    )
    src = re.sub(r"/\*.*?\*/", " ", src, flags=re.DOTALL)
    src = re.sub(r"//[^\n]*", " ", src)
    src = re.sub(r'"""(?:.|\n)*?"""', '""', src)
    src = re.sub(r'"(?:\\.|[^"\\\n])*"', '""', src)
    src = re.sub(r"'(?:\\.|[^'\\\n])*'", "''", src)
    return src


def local_declarations(src: str) -> set[str]:
    """本文件内任意缩进层级的声明（含嵌套 class/object 与 enum 常量）。"""
    names: set[str] = set()
    for m in re.finditer(
        r"(?:^|\n)\s*(?:@\w+(?:\([^)]*\))?\s+)*"
        r"(?:private |internal |public |protected |abstract |sealed |open |data |inner |enum |annotation )*"
        r"(?:class|object|interface|typealias)\s+(\w+)",
        src,
    ):
        names.add(m.group(1))
    for m in re.finditer(r"enum\s+class\s+\w+[^{]*\{([^;{}]*)", src, re.DOTALL):
        for entry in re.split(r",\s*(?![^()]*\))", m.group(1)):
            em = re.match(r"\s*([A-Z_a-z]\w*)", entry)
            if em:
                names.add(em.group(1))
    return names


TOP_FUN_RE = re.compile(r"^(?:@\w+(?:\([^)]*\))?\s+)*(?:fun\s+)([a-z]\w*)\s*\(", re.MULTILINE)


def unique_project_funs(files: list[Path], pkg_decls: dict[str, set[str]]) -> dict[str, str]:
    owners: dict[str, set[str]] = {}
    counts: dict[str, int] = {}
    for f in files:
        src = K.read_text(f)
        m = PKG_RE.search(src)
        pkg = m.group(1) if m else ""
        for name in TOP_FUN_RE.findall(src):
            owners.setdefault(name, set()).add(pkg)
        for name in re.findall(r"\bfun\s+(\w+)\s*[(<]", src):
            counts[name] = counts.get(name, 0) + 1
    return {
        name: next(iter(pkgs))
        for name, pkgs in owners.items()
        if len(pkgs) == 1 and counts.get(name, 0) == 1
    }


def check_file(f: Path, pkg_decls: dict[str, set[str]], global_names: set[str],
               verbose: bool, project_funs: dict[str, str] | None = None) -> list[str]:
    src = K.read_text(f)
    m = PKG_RE.search(src)
    pkg = m.group(1) if m else ""
    own = set(K.declared_symbols(src)) | local_declarations(src)
    imported = {i.group(2) or i.group(1).rsplit(".", 1)[-1] for i in IMPORT_RE.finditer(src)}
    wildcard = {i.group(1) for i in IMPORT_RE.finditer(src) if i.group(1).endswith(".*")}
    same_pkg = pkg_decls.get(pkg, set())
    known = own | imported | same_pkg | global_names | KOTLIN_BUILTINS

    body = strip_noise(src)
    bad: list[str] = []
    for im in IDENT_RE.finditer(body):
        name = im.group(1)
        if name in known or SKIP_SHORT.match(name):
            continue
        start = im.start()
        if start > 0 and body[start - 1] == ".":
            continue
        if wildcard:
            continue
        line = src[: src.find(name, max(0, start))].count("\n") + 1 if verbose else 0
        bad.append(f"{K.rel(f)}: 未解析引用 `{name}`（缺 import 或拼写错误）")
    for name, owner_pkg in (project_funs or {}).items():
        if owner_pkg == pkg or name in own or name in imported or wildcard:
            continue
        if re.search(r"(?<![.\w])" + re.escape(name) + r"\s*\(", body):
            bad.append(f"{K.rel(f)}: 调用了未导入的顶层函数 `{name}`（声明于包 {owner_pkg}）")
    return bad


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--path", default=None, help="只查某个子目录")
    ap.add_argument("--verbose", action="store_true")
    args = ap.parse_args()

    root = Path(args.path) if args.path else K.SRC_ROOT
    files = K.kotlin_files(root)
    all_files = K.kotlin_files()
    pkg_decls, global_names = collect_context(all_files)
    project_funs = unique_project_funs(all_files, pkg_decls)

    bad: list[str] = []
    for f in files:
        bad.extend(check_file(f, pkg_decls, global_names, args.verbose, project_funs))
    print(f"扫描 {len(files)} 个文件，已知外部符号 {len(global_names)} 个")
    return K.report("可疑未解析引用", bad)


if __name__ == "__main__":
    sys.exit(main())
