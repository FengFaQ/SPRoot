#!/usr/bin/env python3
"""Kotlin 源码机械修复器（本机禁编译，用它批量清理 CI 报出的低级错误）。

每个子命令都只做一件可判定的机械变换，绝不做语义推断；不能判定就跳过并报告。
所有写回都走 `ktlib.write_text`（UTF-8 无 BOM + 保留原换行），避免 PowerShell 5.1
重写中文文件时产生乱码。

子命令
------
int-value      委托属性 `var x by remember { mutableIntStateOf(...) }` 下 `x` 已是 Int，
               去掉多余的 `.intValue`（CI 报 "Unresolved reference 'intValue' on
               receiver of type 'Int'"）。
float-value    同上，对应 `.floatValue`。
enum-ref       `Outer.Inner.X` 里 `X` 其实是顶层类型时报 "Unresolved reference"：
               把它改成裸 `X.` 并补上 import。需要 --files / --member 指定。
layout-imports 按源码里实际出现过的调用，补 `androidx.compose.foundation.layout.*`
               的缺失 import。
fix-import     修正 import 的包路径（例如 focusRestorer 在 ui.focus 而不是 foundation）。
add-import     在已排序的 import 段里插入一条 import（幂等）。
               **必须显式给 --files**：默认全工程会把同一条 import 塞进所有 .kt
               （实测误伤 53 个无关文件），因此未指定目标时直接拒绝执行。

用法
----
    python tools/kt_fix.py int-value            # 全工程
    python tools/kt_fix.py enum-ref --file app/src/main/java/.../AuthPage.kt \
                                   --outer SearchStatus --member Status
    python tools/kt_fix.py layout-imports --files <f1> <f2>
    python tools/kt_fix.py fix-import --old androidx.compose.foundation.focusRestorer \
                                     --new androidx.compose.ui.focus.focusRestorer
    python tools/kt_fix.py add-import --symbol com.sproot.manager.ui.util.shouldShowSplitPane \
                                     --files app/src/main/java/.../BottomBar.kt

统一支持 `--dry-run` 只报告不写盘。
"""

from __future__ import annotations

import argparse
import re
import sys

import ktlib

# 委托属性 + State 工厂 → 委托后暴露的类型化值，不能再取 .xxxValue
_STATE_DELEGATES = {
    "mutableIntStateOf": "intValue",
    "mutableLongStateOf": "longValue",
    "mutableFloatStateOf": "floatValue",
    "mutableDoubleStateOf": "doubleValue",
    "mutableStateOf": "value",
}

# androidx.compose.foundation.layout 里会被 Modifier/Composable 直接调用的名字。
# 只收「同名符号在其它包极易混淆」也一并列出，因为补 import 前会先判重。
_LAYOUT_NAMES = {
    "Arrangement",
    "Box",
    "BoxWithConstraints",
    "BoxWithConstraintsScope",
    "Column",
    "ColumnScope",
    "IntrinsicSize",
    "PaddingValues",
    "Row",
    "RowScope",
    "SizeMode",
    "Spacer",
    "WindowInsets",
    "WindowInsetsSides",
    "aspectRatio",
    "asPaddingValues",
    "captionBar",
    "consumeWindowInsets",
    "defaultMinSize",
    "displayCutout",
    "exclude",
    "fillMaxHeight",
    "fillMaxSize",
    "fillMaxWidth",
    "height",
    "heightIn",
    "ime",
    "imePadding",
    "mandatorySystemGestures",
    "navigationBars",
    "navigationBarsPadding",
    "offset",
    "only",
    "padding",
    "requiredHeight",
    "requiredSize",
    "requiredWidth",
    "safeContent",
    "safeDrawing",
    "safeGestures",
    "size",
    "sizeIn",
    "statusBars",
    "statusBarsPadding",
    "systemBars",
    "systemBarsPadding",
    "systemGestures",
    "union",
    "width",
    "widthIn",
    "windowInsetsPadding",
    "wrapContentHeight",
    "wrapContentSize",
    "wrapContentWidth",
}

# WindowInsets 的运算符（`insets.only(...)` / `.union(...)` / `.exclude(...)`）。
# 它们和同名数据类属性/局部变量无法区分（`app.exclude` 是属性不是函数），
# 自动补 import 会误伤，因此只提示、不自动加，需要时用 add-import 显式指定。
_MANUAL_ONLY = {"exclude", "only", "union", "consumeWindowInsets", "safeContent", "wrapContentSize"}

# 这些名字太常见（`val width = ...` / `offset < 0L`），只有当它们以
# `.name(` 的 Modifier 扩展形式出现、且文件内没有同名局部声明时才补 import。
_SHADOWABLE = {"offset", "size", "width", "height", "padding"}

_IMPORT_RE = re.compile(r"^import\s+([\w.`]+)\s*$", re.MULTILINE)


# --------------------------------------------------------------------------- 通用


def _targets(files: list[str]) -> list:
    return ktlib.kotlin_files(*files) if files else ktlib.kotlin_files()


def _apply(path, text: str, dry: bool) -> bool:
    """写回；返回是否真的有变化。"""
    if dry:
        return True
    ktlib.write_text(path, text)
    return True


def _import_block_span(text: str) -> tuple[int, int] | None:
    """返回 import 段在文本中的 [start, end) 偏移（含最后一条 import 之后的换行）。"""
    ms = list(_IMPORT_RE.finditer(text))
    if not ms:
        return None
    return ms[0].start(), ms[-1].end()


def _add_import_line(text: str, fqcn: str) -> tuple[str, bool]:
    """把 fqcn 插进 import 段（按字典序），已存在则原样返回。"""
    if re.search(rf"^import\s+{re.escape(fqcn)}\s*$", text, re.MULTILINE):
        return text, False
    span = _import_block_span(text)
    line = f"import {fqcn}"
    if span is None:
        return text, False
    start, end = span
    lines = text[start:end].split("\n")
    # lines 里可能末位是空串（import 段末尾的换行）
    body = [ln for ln in lines if ln.startswith("import ")]
    tail = [ln for ln in lines if not ln.startswith("import ")]
    body.append(line)
    body.sort(key=lambda s: s[len("import "):].replace("`", ""))
    rebuilt = "\n".join(body + tail)
    return text[:start] + rebuilt + text[end:], True


# ------------------------------------------------------------------------ 子命令


def cmd_int_value(args) -> int:
    return _strip_value_suffix(args, "mutableIntStateOf", "intValue")


def cmd_float_value(args) -> int:
    return _strip_value_suffix(args, "mutableFloatStateOf", "floatValue")


def _strip_value_suffix(args, factory: str, suffix: str) -> int:
    changed = 0
    for path in _targets(args.files):
        text = ktlib.read_text(path)
        # 只认 `var x by remember { <factory>(` / `by remember(...) { <factory>(`
        names = set(
            re.findall(
                rf"\b(?:var|val)\s+(\w+)\s+by\s+remember\s*(?:\([^)]*\))?\s*\{{\s*{factory}\s*\(",
                text,
            )
        )
        if not names:
            continue
        new = text
        hits = 0
        for name in names:
            pattern = re.compile(rf"\b{re.escape(name)}\.{suffix}\b")
            new, n = pattern.subn(name, new)
            hits += n
        if hits:
            _apply(path, new, args.dry_run)
            print(f"  {ktlib.rel(path)}: 去掉 {hits} 处 .{suffix}（委托变量: {', '.join(sorted(names))}）")
            changed += hits
    return ktlib.report(f"{suffix} 清理", [] if changed else [f"未发现可清理的 .{suffix}"])


def cmd_enum_ref(args) -> int:
    outer, member = args.outer, args.member
    full = f"{outer}.{member}"
    changed = 0
    for path in _targets(args.files):
        text = ktlib.read_text(path)
        if f"{full}." not in text:
            continue
        new = text.replace(f"{full}.", f"{member}.")
        new, added = _add_import_line(new, args.import_path or f"com.sproot.manager.ui.component.{member}")
        _apply(path, new, args.dry_run)
        print(f"  {ktlib.rel(path)}: {full}. → {member}.（import {'已补' if added else '已存在'}）")
        changed += 1
    return ktlib.report("枚举/顶层类型引用", [] if changed else [f"未发现 {full}."])


def cmd_fix_import(args) -> int:
    old, new = args.old, args.new
    changed = 0
    for path in _targets(args.files):
        text = ktlib.read_text(path)
        pattern = re.compile(rf"^import\s+{re.escape(old)}\s*$", re.MULTILINE)
        if not pattern.search(text):
            continue
        text2 = pattern.sub(f"import {new}", text)
        text2, _ = _add_import_line(text2, new)
        _apply(path, text2, args.dry_run)
        print(f"  {ktlib.rel(path)}: {old} → {new}")
        changed += 1
    return ktlib.report("import 包路径修正", [] if changed else [f"未发现 {old}"])


def cmd_add_import(args) -> int:
    # 守卫：这个子命令只会往单个/少数文件里补一条 import。默认全工程会把同一条
    # import 塞进所有 .kt（实测一次误改 53 个无关文件），因此未指定目标时直接拒绝。
    if not args.files:
        print("== 补 import ==\n  拒绝执行：add-import 必须显式指定 --files（默认全工程会误伤所有文件）")
        return 2
    changed = 0
    for path in _targets(args.files):
        text = ktlib.read_text(path)
        new, added = _add_import_line(text, args.symbol)
        if not added:
            continue
        _apply(path, new, args.dry_run)
        print(f"  {ktlib.rel(path)}: + import {args.symbol}")
        changed += 1
    return ktlib.report("补 import", [] if changed else [f"{args.symbol} 已存在或文件无 import 段"])


def _strip_literals(text: str) -> str:
    """去掉注释与字符串字面量，避免把 "exclude" 这种文案误判成函数调用。"""
    out: list[str] = []
    i, n = 0, len(text)
    while i < n:
        ch = text[i]
        if ch == "/" and i + 1 < n and text[i + 1] == "/":
            while i < n and text[i] != "\n":
                i += 1
        elif ch == "/" and i + 1 < n and text[i + 1] == "*":
            i += 2
            while i + 1 < n and not (text[i] == "*" and text[i + 1] == "/"):
                i += 1
            i += 2
        elif ch == '"':
            if text.startswith('"""', i):
                end = text.find('"""', i + 3)
                i = n if end < 0 else end + 3
            else:
                i += 1
                while i < n and text[i] != '"':
                    i += 2 if text[i] == "\\" else 1
                i += 1
            out.append(" ")
        else:
            out.append(ch)
            i += 1
    return "".join(out)


def cmd_layout_imports(args) -> int:
    changed = 0
    for path in _targets(args.files):
        text = ktlib.read_text(path)
        body = _strip_literals(_IMPORT_RE.sub("", text))
        missing: list[str] = []
        for name in sorted(_LAYOUT_NAMES):
            # 已 import 过（任意包）就跳过，宁可漏补也不重叠
            if re.search(rf"^import\s+[\w.]*\.{re.escape(name)}\s*$", text, re.MULTILINE):
                continue
            if name in _MANUAL_ONLY:
                continue
            if name in _SHADOWABLE:
                # 只认 `Modifier.xxx(` / `.xxx(` 这类扩展调用，并要求无同名局部声明
                if re.search(rf"\b(?:val|var|fun)\s+{re.escape(name)}\b", body):
                    continue
                if not re.search(rf"\.{re.escape(name)}\s*\(", body):
                    continue
            elif not re.search(rf"\b{re.escape(name)}\s*[.(<]", body):
                continue
            missing.append(name)
        if not missing:
            continue
        new = text
        for name in missing:
            new, _ = _add_import_line(new, f"androidx.compose.foundation.layout.{name}")
        _apply(path, new, args.dry_run)
        print(f"  {ktlib.rel(path)}: + {', '.join(missing)}")
        changed += len(missing)
    print(f"== layout import 补全 ==\n  补 {changed} 条" if changed else "== layout import 补全 ==\n  OK（无缺失）")
    return 0


# --------------------------------------------------------------------------- 入口


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(description="Kotlin 机械修复器（禁编译环境的替代品）")
    p.add_argument("--dry-run", action="store_true", help="只报告不写盘")
    sub = p.add_subparsers(dest="cmd", required=True)

    def add(name: str, fn, help_: str):
        sp = sub.add_parser(name, help=help_)
        sp.add_argument("--files", nargs="*", default=[], help="限定文件/目录（默认全工程）")
        sp.add_argument("--dry-run", action="store_true", default=argparse.SUPPRESS)
        sp.set_defaults(func=fn)
        return sp

    add("int-value", cmd_int_value, "去掉委托 Int 变量的 .intValue")
    add("float-value", cmd_float_value, "去掉委托 Float 变量的 .floatValue")

    sp = add("enum-ref", cmd_enum_ref, "把 Outer.Inner.X 改成顶层 X. 并补 import")
    sp.add_argument("--outer", required=True, help="外层名字，如 SearchStatus")
    sp.add_argument("--member", required=True, help="真实为顶层类型的名字，如 Status")
    sp.add_argument("--import-path", default=None, help="显式指定 import 全名")

    sp = add("fix-import", cmd_fix_import, "修正 import 包路径")
    sp.add_argument("--old", required=True)
    sp.add_argument("--new", required=True)

    sp = add("add-import", cmd_add_import, "插入一条 import（幂等）")
    sp.add_argument("--symbol", required=True, help="完整 FQCN")

    add("layout-imports", cmd_layout_imports, "补 androidx.compose.foundation.layout 的缺失 import")
    return p


def main() -> int:
    args = build_parser().parse_args()
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
