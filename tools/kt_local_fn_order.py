#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""检查「局部函数声明晚于使用」——Kotlin 里这是硬错误，但静态语法检查抓不到。

背景
----
2026-12-09 的真实事故：`ModulesPage.kt` 里把 `undoUninstallModule` /
`runModuleAction` 两个**局部函数**写在了 `return` 之后（详情页分支之后），
而详情页分支里的 `onUndoUninstall = { undoUninstallModule(detail) }` 在它之前。
`check_kt_syntax.py` 只看括号/花括号配平，`kt_missing_imports.py` 只匹配大写开头
的调用（避开枚举常量海量误报），两个都没抓到 —— 直到 GitHub Actions 真编译才报
`Unresolved reference 'undoUninstallModule'.`。

Kotlin 的规则很干脆：**局部函数必须先声明后使用**（局部函数不具备提升）。所以
「同一顶层声明体内，某个名字在它的 `fun name(` 声明行之前就被当函数调用」一定错。

判定范围与去噪
--------------
只报同时满足全部条件的行，宁可漏报也不误报：

1. 名字是**局部**声明（缩进 > 0 的 `fun name(`），不是顶层 fun；
2. 使用点与声明点落在**同一个顶层声明体**内（用 `kt_outline.parse_decls` 的行区间界定，
   跨顶层声明的同名调用不算 —— 那是另一个作用域）；
3. 使用行 < 声明行；
4. 文件里**没有**同名顶层声明（有的话可能是解析到它，不能断言是错）；
5. 不是 `fun` 的递归声明头、不匹配 `object.` / 变量名（要求前面不是 `.`，避免把
   `foo.bar(` 的 `bar` 当成本文件的局部函数）。

用法
----
    python tools/kt_local_fn_order.py                 # 检查全工程
    python tools/kt_local_fn_order.py --path ui/pages # 只查某个目录
    python tools/kt_local_fn_order.py --verbose       # 打印每个被检查的局部函数

退出码：0 = 无问题；1 = 有问题（可接进 CI）。
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import kt_outline  # noqa: E402
import ktlib  # noqa: E402

# 缩进 > 0 的 `fun name(` —— 局部函数（顶层 fun 缩进为 0）。
LOCAL_FUN_RE = re.compile(r"^(?P<indent>[ \t]+)(?:(?:private|internal|public|protected|inline|suspend|operator)\s+)*fun\s+(?:<[^>]*>\s*)?(?P<name>\w+)\s*\(", re.M)

# 顶层 `fun name(` —— 用来做「存在同名顶层声明就放行」的去噪。
TOP_FUN_RE = re.compile(r"^(?:(?:private|internal|public|protected|inline|suspend|operator|override|open|abstract|actual|expect)\s+)*fun\s+(?:<[^>]*>\s*)*(?:[\w.]+\.)?(?P<name>\w+)\s*\(", re.M)


def _line_of(text: str, offset: int) -> int:
    return text.count("\n", 0, offset) + 1


def check_file(path: Path) -> list[str]:
    """返回该文件里的问题描述（已格式化），无问题返回空列表。"""
    text = ktlib.read_text(path)
    clean = kt_outline.strip_literals_and_comments(text)

    top_names = {m.group("name") for m in TOP_FUN_RE.finditer(clean)}

    decls = [
        m for m in LOCAL_FUN_RE.finditer(clean)
        if m.group("name") not in top_names
    ]
    if not decls:
        return []

    # 顶层声明区间：判断「使用点与声明点是否同作用域」。
    # Decl 的字段是 `line`（声明起始行）与 `body_end`（函数体 '}' 行，-1 表示无块体）。
    #
    # 只保留 kind == "fun" 的顶层声明 —— 这是关键去噪：`class` / `object` 里的**成员函数**
    # 在 Kotlin 里是顺序无关的（可以先用后声明），只有**局部函数**（声明在另一个 fun 体内）
    # 才必须先声明后使用。若把成员函数也纳入，`BgEffectPainter`、`SecretStore` 这类正常
    # 代码会全线误报（实测 10 条假阳性）。
    tops = [
        (d.line, d.body_end if d.body_end > 0 else d.line)
        for d in kt_outline.parse_decls(text)
        if d.kind == "fun"
    ]

    def top_index(line: int) -> int:
        for idx, (start, end) in enumerate(tops):
            if start <= line <= end:
                return idx
        return -1

    problems: list[str] = []
    for m in decls:
        name = m.group("name")
        decl_line = _line_of(clean, m.start())
        decl_top = top_index(decl_line)
        # decl_top == -1 表示这个「缩进 > 0 的 fun」并不在任何顶层 fun 体内 ——
        # 它其实是 `class` / `object` 里的**成员函数**（或注解类、companion object 等）。
        # 成员函数顺序无关（可先用后声明），必须整条跳过；否则 -1 与使用点的 -1 相等，
        # 会把类成员误判成本地函数（实测 BgEffectPainter / BgEffectModifier / HomePage
        # 的 companion object 共 8 条假阳性）。
        if decl_top < 0:
            continue
        # 名字作为函数调用出现的位置：前面不是 '.'（排除 obj.name( 的属性调用）。
        call_re = re.compile(r"(?<![.\w])" + re.escape(name) + r"\s*\(")
        for cm in call_re.finditer(clean):
            call_line = _line_of(clean, cm.start())
            if call_line >= decl_line:
                continue
            if top_index(call_line) != decl_top:
                continue
            # 声明头自身（`fun name(`）不会命中 call_re 的 (?<![.\w])，但 `>` 泛型形态可能，
            # 这里再用行内容兜一层：跳过所有局部 fun 声明行。
            head = clean.splitlines()[call_line - 1] if call_line - 1 < len(clean.splitlines()) else ""
            if re.search(r"\bfun\s+" + re.escape(name) + r"\s*\(", head):
                continue
            problems.append(
                f"{ktlib.rel(path)}:{call_line} 调用 `{name}(` 出现在它的局部声明"
                f"（第 {decl_line} 行）之前 —— Kotlin 局部函数必须先声明后使用"
            )
    return problems


SELF_TEST_CASES = [
    (
        "bad-local-fn-after-use",
        """
@Composable
fun Demo() {
    val x = 1
    if (x > 0) {
        beforeUse()
        return
    }
    fun beforeUse() { println("x") }
}
""",
        1,
    ),
    (
        "good-local-fn-before-use",
        """
@Composable
fun Demo() {
    fun beforeUse() { println("x") }
    val x = 1
    if (x > 0) {
        beforeUse()
        return
    }
}
""",
        0,
    ),
    (
        "good-member-fn-any-order",
        """
class Holder {
    fun callIt() { helper() }
    fun helper() { }
}
""",
        0,
    ),
    (
        "good-cross-scope-same-name",
        """
fun outerA() {
    helper()
}

fun outerB() {
    fun helper() { }
    helper()
}
""",
        0,
    ),
]


def run_self_test() -> int:
    """用内置正/负样本验证检查器本身：负样本必须报，正样本必须不报。"""
    import tempfile

    failures = 0
    for label, src, expected in SELF_TEST_CASES:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "Sample.kt"
            path.write_text(src, encoding="utf-8")
            try:
                got = len(check_file(path))
            except Exception as exc:  # pragma: no cover
                print(f"[self-test] {label}: ✗ 抛异常 {exc}")
                failures += 1
                continue
        ok = got == expected
        mark = "✓" if ok else "✗"
        print(f"[self-test] {label}: {mark} 期望 {expected} 条，实得 {got} 条")
        if not ok:
            failures += 1

    if failures:
        print(f"\nRESULT: SELF-TEST FAIL（{failures} 个用例不符预期）")
        return 1
    print(f"\nRESULT: SELF-TEST PASS（{len(SELF_TEST_CASES)} 个用例全部符合预期）")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="检查局部函数调用早于声明（Kotlin 硬错误）")
    parser.add_argument("--path", default=None, help="只检查该目录（仓库相对路径）")
    parser.add_argument("--verbose", action="store_true", help="打印每个被检查的局部函数")
    parser.add_argument("--self-test", action="store_true", help="用内置样本验证检查器自身")
    args = parser.parse_args(argv)

    if args.self_test:
        return run_self_test()

    root = ktlib.repo_root()
    if args.path:
        files = sorted((root / args.path).rglob("*.kt"))
    else:
        files = ktlib.kotlin_files()

    total_decls = 0
    problems: list[str] = []
    for path in files:
        try:
            found = check_file(path)
        except Exception as exc:  # pragma: no cover - 单文件异常不应中断全量检查
            problems.append(f"{ktlib.rel(path)}: 解析失败 {exc}")
            continue
        problems.extend(found)
        if args.verbose:
            text = ktlib.read_text(path)
            clean = kt_outline.strip_literals_and_comments(text)
            n = len(list(LOCAL_FUN_RE.finditer(clean)))
            if n:
                total_decls += n
                print(f"  {ktlib.rel(path)}: {n} 个局部函数")

    print(f"kt_local_fn_order: {len(files)} Kotlin file(s), {len(problems)} problem(s)")
    for p in problems:
        print(f"  [错误] {p}")
    return 1 if problems else 0


if __name__ == "__main__":
    raise SystemExit(main())
