#!/usr/bin/env python3
"""校验 miuix composable 的**具名参数类型**（不只是参数名）。

`miuix_params.py` 只检查「名字是否是这个 composable 的合法具名参数」，但一个参数
名字合法、类型却传错时，同一处调用一样编译不过 —— 2026-12-09 的 CI 失败就是实例：

    app/src/main/java/com/sproot/manager/ui/pages/SettingsPage.kt
      471:42  错误  Argument type mismatch: actual type is 'Color',
                     but 'BasicComponentColors' was expected.

（`ArrowPreference(titleColor = colorScheme.error)`；miuix 的 `titleColor` 形参类型是
`top.yukonga.miuix.kmp.basic.BasicComponentColors`，`Color` 传不进去。）

## 原理

miuix 的 composable 编译后，每个函数在 `Code` 里都带一条
`C(函数名)N(参数名,参数名,…)` 的 source-information 字符串（Compose 编译器写的），
同一个方法块里还有 `descriptor: (JVM 类型描述符)`。两者的实参数量一一对应，
于是可以把「参数名 -> JVM 类型」对齐起来。

## 只查能判定的两类

Kotlin 源里没有类型信息，做全量类型推导不现实。这里只抓两类**确定错**的形状：

1. **期望是 miuix 的 `*Colors` 包装类型，实参却是裸 `Color`**
   （`colorScheme.xxx` / `Color(...)` / `Color.White` / `colorScheme.xxx.copy(alpha = …)`）。
2. **期望是 `Color`（JVM `J`），实参却是 `*Defaults.xxxColors(...)` / `*Defaults.titleColor(...)`
   这类返回包装类型的工厂**。

两类互为镜像，覆盖「该包一层却直接传色值」与「该传色值却包了一层」。
其它类型组合一律不报（宁可漏报不误报）。

用法:
    python tools/miuix_arg_types.py --extract     # 重建类型缓存
    python tools/miuix_arg_types.py               # 校验全部调用点
    python tools/miuix_arg_types.py --fn ArrowPreference   # 看某函数的参数名->类型
    python tools/miuix_arg_types.py --self-test   # 自检（正/负样本）
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

import ktlib as K
import miuix_params as MP

CACHE = K.repo_root() / "tools" / ".miuix_arg_types.json"
JAVAP = MP.JAVAP
GRADLE_HOME = MP.GRADLE_HOME

# `C(ArrowPreference)N(title,modifier,…)` —— Compose 编译器写入的 source information
N_RE = re.compile(r"C\((\w+)\)N\(([^)]*)\)")
# descriptor: (Ljava/lang/String;Landroidx/…/BasicComponentColors;J)V
DESC_RE = re.compile(r"^\s*descriptor: \((.*)\)", re.M)
# 方法头。**必须允许 `-`**：Compose 编译器会给带默认值的 composable 改写成
# `BadgedBox-XXXX(...)` 这种 mangled 名字，`\w+` 匹配不到，块边界就会错位，
# 导致把上一个方法的 N(...) 和下一个方法的 descriptor 配对（实测 65/65 全错位）。
METHOD_HEAD_RE = re.compile(r"^  public (?:static )?(?:final )?[\w.$\[\]]+ ([\w$-]+)\(", re.M)

# 包装类型：类型名以 Colors 结尾的 miuix 颜色容器
WRAPPER_SUFFIX = "Colors"

# 期望是包装类型、实参却是裸 Color 的形状
BARE_COLOR_PATTERNS = [
    re.compile(r"^(?:MiuixTheme\.)?colorScheme\.[A-Za-z_]\w*$"),
    re.compile(r"^(?:MiuixTheme\.)?colorScheme\.[A-Za-z_]\w*\.copy\s*\("),
    re.compile(r"^Color\s*\("),
    re.compile(r"^Color\.[A-Za-z]\w*$"),
]
# 期望是 Color（JVM `J`）、实参却是包装类型工厂的形状（`BasicComponentDefaults.titleColor(...)` 等）
WRAPPER_FACTORY_RE = re.compile(r"^[A-Z]\w*Defaults\.\w+\s*\(")


def find_jars() -> list[Path]:
    return sorted(GRADLE_HOME.glob("caches/9.9.3/transforms/*/transformed/miuix-*/jars/classes.jar"))


def split_descriptor(desc: str) -> list[str]:
    """把 `Ljava/lang/String;IJ[LFoo;` 拆成类型 token 列表。"""
    out: list[str] = []
    i, n = 0, len(desc)
    while i < n:
        c = desc[i]
        if c == "L":
            j = desc.find(";", i)
            if j < 0:
                break
            out.append(desc[i + 1 : j])
            i = j + 1
        elif c == "[":
            # 数组：整个算一个参数，类型记为 `[<elem>`
            j = i + 1
            while j < n and desc[j] == "[":
                j += 1
            if j < n and desc[j] == "L":
                k = desc.find(";", j)
                out.append("[" + desc[j + 1 : k])
                i = k + 1
            else:
                out.append("[" + desc[j])
                i = j + 1
        else:
            out.append(c)  # 基本类型：I J F D Z B C S V
            i += 1
    return out


def dot_type(jvm: str) -> str:
    """`top/yukonga/miuix/kmp/basic/BasicComponentColors` -> 全限定点名。"""
    if jvm.startswith("["):
        return jvm
    if "/" in jvm:
        return jvm.replace("/", ".")
    return jvm  # 基本类型单字符


def extract_from_jar(jar: Path) -> dict[str, list[list[list[str]]]]:
    """返回 {函数名: [ [ [参数名, 类型], … ], … ]}。"""
    names = subprocess.run(
        [str(JAVAP.parent / "jar.exe"), "tf", str(jar)],
        capture_output=True, text=True, check=True,
    ).stdout.splitlines()
    kt_classes = [c[:-6].replace("/", ".") for c in names if c.endswith("Kt.class") and "$" not in c]
    if not kt_classes:
        return {}
    out = subprocess.run(
        [str(JAVAP), "-v", "-p", "-cp", str(jar), *kt_classes],
        capture_output=True, text=True, errors="replace", check=True,
    ).stdout

    found: dict[str, list[list[list[str]]]] = {}
    seen: dict[str, set[tuple[tuple[str, str], ...]]] = {}

    # 按方法块切：每个块以 "  public … Name(" 开头
    heads = list(METHOD_HEAD_RE.finditer(out))
    for idx, head in enumerate(heads):
        end = heads[idx + 1].start() if idx + 1 < len(heads) else len(out)
        block = out[head.start() : end]
        # **必须按方法头名字挑 `C(name)N(…)`**，不能取块内第一个：一个方法块里还会
        # 夹着它自己的 `private … $lambda$N(...)` 方法（那些方法不匹配 METHOD_HEAD_RE，
        # 因为只匹配 public），其中也有 `C(...)N(...)`，先到先得会错配到邻函数。
        # 带默认值的 composable 会被改写成 `BadgedBox-abc12`，比对时取 `-` 前的基名。
        base = head.group(1).split("-")[0]
        nm = re.search(r"C\(" + re.escape(base) + r"\)N\(([^)]*)\)", block)
        # descriptor 也必须紧跟在方法头之后（第一个 descriptor 就是本方法的）
        dm = DESC_RE.search(block)
        if not nm or not dm:
            continue
        fn = base
        param_names = [p.split(":", 1)[0].strip() for p in nm.group(1).split(",")]
        param_types = split_descriptor(dm.group(1))
        # 去掉尾部 Composer / int：`split_descriptor` 返回时已剥掉 `L`/`;`，
        # Composer 的类型名是 `androidx/compose/runtime/Composer`（**不带前导 L**）。
        while param_types and param_types[-1] in {"I", "androidx/compose/runtime/Composer"}:
            param_types.pop()
        if len(param_names) != len(param_types):
            # 对齐失败就跳过这个变体，不猜测
            continue
        pairs = [(n, dot_type(t)) for n, t in zip(param_names, param_types) if n]
        key = tuple(pairs)
        bucket = seen.setdefault(fn, set())
        if key in bucket:
            continue
        bucket.add(key)
        found.setdefault(fn, []).append(pairs)
    return found


def build_cache() -> dict[str, list[list[list[str]]]]:
    merged: dict[str, list[list[list[str]]]] = {}
    jars = find_jars()
    print(f"扫描 {len(jars)} 个 miuix classes.jar")
    for jar in jars:
        for fn, variants in extract_from_jar(jar).items():
            bucket = merged.setdefault(fn, [])
            existing = {tuple(tuple(p) for p in v) for v in bucket}
            for v in variants:
                key = tuple(tuple(p) for p in v)
                if key not in existing:
                    bucket.append(v)
                    existing.add(key)
    CACHE.write_text(json.dumps(merged, ensure_ascii=False, indent=0, sort_keys=True), encoding="utf-8")
    total = sum(len(v) for v in merged.values())
    print(f"提取 {len(merged)} 个 composable 的参数类型（{total} 个重载签名）-> {CACHE}")
    return merged


def load_cache() -> dict[str, list[list[list[str]]]]:
    if not CACHE.exists():
        return build_cache()
    return json.loads(CACHE.read_text(encoding="utf-8"))


def named_args(body: str) -> list[tuple[str, str]]:
    """从调用点实参文本里取 `(参数名, 表达式原文)`，只取顶层具名实参。

    位置实参（没有 `name =` 前缀）跳过 —— 名字未知无从比对。
    """
    out: list[tuple[str, str]] = []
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
        if depth == 0 and (c.isalpha() or c == "_"):
            m = MP.NAME_RE.match(body, k)
            if m:
                rest = body[m.end() :].lstrip()
                if rest.startswith("=") and not rest.startswith("=="):
                    # 取等号右边的表达式（到下一个顶层逗号为止）
                    start = m.end() + (len(body[m.end() :]) - len(rest)) + 1
                    j, d2 = start, 0
                    while j < n:
                        ch = body[j]
                        if ch in "([{":
                            d2 += 1
                        elif ch in ")]}":
                            if d2 == 0:
                                break
                            d2 -= 1
                        elif ch == "," and d2 == 0:
                            break
                        elif ch in "\"'":
                            q2 = ch
                            j += 1
                            while j < n and body[j] != q2:
                                if body[j] == "\\":
                                    j += 1
                                j += 1
                        j += 1
                    out.append((m.group(0), body[start:j].strip()))
                    k = j
                    continue
                k = m.end()
                continue
        k += 1
    return out


def is_bare_color(expr: str) -> bool:
    return any(p.match(expr) for p in BARE_COLOR_PATTERNS)


def is_wrapper_factory(expr: str) -> bool:
    return bool(WRAPPER_FACTORY_RE.match(expr))


def check_expr(expected: str, expr: str) -> str | None:
    """返回错误说明；None 表示没发现问题。"""
    # 1) 期望包装类型，实参是裸 Color
    if expected.endswith(WRAPPER_SUFFIX) and is_bare_color(expr):
        return f"期望 `{expected}`，实参 `{expr}` 是 `Color`（要包一层，如 `…Defaults.titleColor(color)`）"
    # 2) 期望 Color（JVM long = `J`），实参是包装类型工厂
    if expected == "J" and is_wrapper_factory(expr):
        return f"期望 `Color`（long），实参 `{expr}` 返回包装类型 `*Colors`（应传 `.color` 或直接传色值）"
    return None


def check_file(path: Path, types: dict, local: set[str]) -> list[str]:
    src = K.read_text(path)
    problems: list[str] = []
    for fn in sorted({m.group(1) for m in MP.CALL_RE.finditer(src)}):
        variants = types.get(fn)
        if not variants or fn in local:
            continue
        # 参数名 -> 该名字在所有变体里出现过的类型集合
        by_name: dict[str, set[str]] = {}
        for v in variants:
            for name, typ in v:
                by_name.setdefault(name, set()).add(typ)
        for line, body in _call_bodies(src, fn):
            for name, expr in named_args(body):
                expected_set = by_name.get(name)
                if not expected_set:
                    continue
                # 任一变体认为合法就算合法（重载解析交给编译器）
                errs = [check_expr(t, expr) for t in expected_set]
                if all(e is not None for e in errs) and errs:
                    problems.append(f"{K.rel(path)}:{line}: `{fn}({name} = …)` {errs[0]}")
    return problems


def _call_bodies(src: str, fn: str):
    for m in MP.CALL_RE.finditer(src):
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
        yield line, src[i : j - 1]


SELF_TEST_CASES = [
    # (标题, 代码, 期望条数)
    (
        "bad-bare-color-to-wrapper",
        """package t
import top.yukonga.miuix.kmp.preference.ArrowPreference

fun f() {
    ArrowPreference(title = "x", titleColor = colorScheme.error)
}
""",
        1,
    ),
    (
        "good-wrapped-color",
        """package t
import top.yukonga.miuix.kmp.preference.ArrowPreference

fun f() {
    ArrowPreference(title = "x", titleColor = BasicComponentDefaults.titleColor(colorScheme.error))
}
""",
        0,
    ),
    (
        "good-plain-string",
        """package t
import top.yukonga.miuix.kmp.preference.ArrowPreference

fun f() {
    ArrowPreference(title = "x", summary = "y")
}
""",
        0,
    ),
]


def run_self_test(types: dict) -> int:
    import tempfile

    ok = True
    with tempfile.TemporaryDirectory() as td:
        for title, code, expect in SELF_TEST_CASES:
            p = Path(td) / f"{title}.kt"
            p.write_text(code, encoding="utf-8")
            found = check_file(p, types, set())
            good = len(found) == expect
            print(f"[self-test] {title}: {'✓' if good else '✗'} 期望 {expect} 条，实得 {len(found)} 条")
            if not good:
                ok = False
                for f in found:
                    print("      ", f)
    if not ok:
        print("RESULT: SELF-TEST FAIL")
        return 1
    print("RESULT: SELF-TEST PASS（3 个用例全部符合预期）")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--extract", action="store_true")
    ap.add_argument("--fn", default=None)
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()

    if args.extract:
        build_cache()
        return 0

    types = load_cache()

    if args.fn:
        variants = types.get(args.fn)
        if not variants:
            print(f"{args.fn}: 未找到")
            return 0
        for i, v in enumerate(variants, 1):
            print(f"{args.fn} [变体 {i}/{len(variants)}]:")
            for name, typ in v:
                print(f"    {name}: {typ}")
        return 0

    if args.self_test:
        return run_self_test(types)

    files = sorted(K.SRC_ROOT.rglob("*.kt"))
    local: set[str] = set()
    for f in files:
        local |= K.declared_symbols(K.read_text(f))

    bad: list[str] = []
    for f in files:
        bad.extend(check_file(f, types, local))
    print(f"校验 {len(files)} 个文件的具名参数类型（{len(types)} 个 miuix composable）")
    return K.report("参数类型不符", bad)


if __name__ == "__main__":
    sys.exit(main())
