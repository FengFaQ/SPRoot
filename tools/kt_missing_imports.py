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
# 只匹配「大写开头 + 紧跟 ( 或 <」的标识符：即构造/函数调用或泛型实参。
# 这样能排除枚举常量、常量名等大量误报。
IDENT_RE = re.compile(r"\b([A-Z][A-Za-z0-9_]*)\s*(?=[(<])")

# 枚举体内部的常量声明：`EXPANDED,` / `EXPANDED;` —— 直接不参与匹配（上面已排除）
ENUM_BODY_RE = re.compile(r"enum\s+class\s+\w+[^{]*\{([^}]*)\}", re.DOTALL)

# Kotlin 关键字与内置类型/函数（大写开头的部分）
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
    # 注解 / 内置声明
    "Composable", "Immutable", "Stable", "Preview", "Suppress", "Deprecated", "JvmStatic",
    "JvmField", "JvmOverloads", "JvmName", "Target", "Retention", "OptIn",
    "ReadOnlyComposable", "NonRestartableComposable", "DisposableEffect", "SideEffect",
    "TODO", "error",
    # 常见常量
    "MAX_VALUE", "MIN_VALUE", "POSITIVE_INFINITY", "NEGATIVE_INFINITY", "NAN",
}

# 单字母 / 纯大写短名通常是泛型参数、枚举常量或日志 TAG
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
    # enum class 的常量区（常量名后常跟构造参数，会被误判为函数调用）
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
    # enum 常量：`enum class X(...) : Y(...) { A(...), B(...) }` 里逗号/大括号后的首标识符
    for m in re.finditer(r"enum\s+class\s+\w+[^{]*\{([^;{}]*)", src, re.DOTALL):
        for entry in re.split(r",\s*(?![^()]*\))", m.group(1)):
            em = re.match(r"\s*([A-Z_a-z]\w*)", entry)
            if em:
                names.add(em.group(1))
    return names


def check_file(f: Path, pkg_decls: dict[str, set[str]], global_names: set[str],
               verbose: bool) -> list[str]:
    src = K.read_text(f)
    m = PKG_RE.search(src)
    pkg = m.group(1) if m else ""
    own = set(K.declared_symbols(src)) | local_declarations(src)
    imported = {i.group(2) or i.group(1).rsplit(".", 1)[-1] for i in IMPORT_RE.finditer(src)}
    # 星号 import 覆盖整个包
    wildcard = {i.group(1) for i in IMPORT_RE.finditer(src) if i.group(1).endswith(".*")}
    same_pkg = pkg_decls.get(pkg, set())
    known = own | imported | same_pkg | global_names | KOTLIN_BUILTINS

    body = strip_noise(src)
    bad: list[str] = []
    for im in IDENT_RE.finditer(body):
        name = im.group(1)
        if name in known or SKIP_SHORT.match(name):
            continue
        # 只关心「作为类型/函数/对象被使用」的位置：前面不是 `.`（成员访问）
        start = im.start()
        if start > 0 and body[start - 1] == ".":
            continue
        # 排除 @Annotation 之外的装饰器名（已含在 known 的情况）
        if wildcard:
            continue
        line = src[: src.find(name, max(0, start))].count("\n") + 1 if verbose else 0
        bad.append(f"{K.rel(f)}: 未解析引用 `{name}`（缺 import 或拼写错误）")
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

    bad: list[str] = []
    for f in files:
        bad.extend(check_file(f, pkg_decls, global_names, args.verbose))
    print(f"扫描 {len(files)} 个文件，已知外部符号 {len(global_names)} 个")
    return K.report("可疑未解析引用", bad)


if __name__ == "__main__":
    sys.exit(main())
