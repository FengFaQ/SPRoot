#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""kt_outline.py —— Kotlin 源文件「结构大纲」提取器。

用途：复刻 KernelSU UI 时，需要对比 KSU 原版与 SPRoot 移植版的结构差异，
但两侧单文件动辄 500~1400 行，整文件读取代价过高。本工具只输出骨架：
  - 顶层声明（class / object / enum / data class / fun）及其行号与签名首行
  - @Composable 函数列表（含参数签名）
  - 每个函数体内的 UI 调用统计（Card / Preference / GlassXxx / Icon ...）
  - 可选：函数体内的调用树（缩进反映花括号层级）

用法：
  python tools/kt_outline.py <file> [<file> ...]
  python tools/kt_outline.py --decls-only <file>
  python tools/kt_outline.py --calls <file>            # 只列函数体内的调用（带缩进层级）
  python tools/kt_outline.py --compose <file>          # 只列 @Composable 签名
  python tools/kt_outline.py --count <file>            # UI 调用计数表（对比复刻进度）
  python tools/kt_outline.py --diff <ksu.kt> <spr.kt>  # 两侧 UI 调用计数差异

设计约束：
  - 纯文本处理，不依赖 gradle / kotlinc，符合「本机禁止编译」约束；
  - 词法级剥离注释与字符串，避免把文案里的 "(...)" 当成调用；
  - 判不准就跳过，绝不猜测。
"""

from __future__ import annotations

import argparse
import re
import sys
from dataclasses import dataclass, field

# UI 调用计数关注的符号：复刻覆盖率基本由这些决定。
UI_SYMBOLS = [
    "GlassTopAppBar", "GlassNavigationBar", "GlassNavigationRail", "GlassIconButton",
    "GlassCard", "GlassDialog", "GlassPopupItem", "GlassDropdownPreference",
    "GlassSegmentedTabRow", "GlassTabRow", "GlassTextField", "GlassMenuButton",
    "GlassSearchButton", "GlassFloatingActionButton", "GlassBottomSheet",
    "Card", "BasicComponent", "ArrowPreference", "SwitchPreference",
    "SliderPreference", "DropdownPreference", "SuperArrowPreference",
    "SearchPager", "ScrollToTopOnChange", "PullToRefresh", "WarningCard",
    "StatusTag", "Scaffold", "TopAppBar", "LazyColumn", "LazyVerticalGrid",
    "HorizontalPager", "Text", "TextButton", "IconButton", "Icon",
    "HorizontalDivider", "BgEffectBackground", "ThemePreviewCard",
]

DECL_RE = re.compile(
    r"^(?:@\w+(?:\([^)]*\))?\s+)*"          # 注解（可多个）
    r"(?:(?:public|private|internal|protected|inline|suspend|operator|tailrec|"
    r"override|open|abstract|actual|expect|value|data|enum|sealed|annotation|fun\s+interface)\s+)*"
    r"(?P<kind>fun|class|object|interface)\s+"
    r"(?P<name>[A-Za-z_][\w]*)",
)
COMPOSABLE_RE = re.compile(r"^@Composable\b")


@dataclass
class Decl:
    kind: str
    name: str
    line: int                 # 1-based，声明所在行
    signature: str            # 拼接后的签名（到第一个 '{' 或 '=' 为止）
    annotations: list[str] = field(default_factory=list)
    body_start: int = -1      # 函数体 '{' 所在行（1-based）
    body_end: int = -1        # 函数体 '}' 所在行
    calls: list[tuple[int, str]] = field(default_factory=list)  # (缩进深度, 调用名)

    @property
    def is_composable(self) -> bool:
        return any(a.startswith("@Composable") for a in self.annotations)


def strip_literals_and_comments(text: str) -> str:
    """把注释与字符串内容替换成空格，保留换行与字符位置（用于安全正则匹配）。"""
    out: list[str] = []
    i, n = 0, len(text)
    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if ch == "/" and nxt == "/":
            j = text.find("\n", i)
            if j < 0:
                out.append(" " * (n - i))
                break
            out.append(" " * (j - i))
            i = j
        elif ch == "/" and nxt == "*":
            j = text.find("*/", i + 2)
            j = n if j < 0 else j + 2
            out.append("".join(c if c == "\n" else " " for c in text[i:j]))
            i = j
        elif text.startswith('"""', i):
            j = text.find('"""', i + 3)
            j = n if j < 0 else j + 3
            out.append("".join(c if c == "\n" else " " for c in text[i:j]))
            i = j
        elif ch in ('"', "'"):
            quote = ch
            j = i + 1
            while j < n:
                if text[j] == "\\":
                    j += 2
                    continue
                if text[j] == quote:
                    j += 1
                    break
                if text[j] == "\n" and quote == "'":
                    break
                j += 1
            out.append("".join(c if c == "\n" else " " for c in text[i:j]))
            i = j
        else:
            out.append(ch)
            i += 1
    return "".join(out)


def _find_block_end(clean: str, start_idx: int) -> int:
    """从 start_idx 处的 '{' 起，返回匹配 '}' 的索引；找不到返回 -1。"""
    depth = 0
    for k in range(start_idx, len(clean)):
        if clean[k] == "{":
            depth += 1
        elif clean[k] == "}":
            depth -= 1
            if depth == 0:
                return k
    return -1


def _line_offsets(clean: str) -> list[int]:
    """返回每行起始的绝对字符偏移（0-based 行号索引）。"""
    offs = [0]
    for k, c in enumerate(clean):
        if c == "\n":
            offs.append(k + 1)
    return offs


def _scan_decl(clean: str, start_abs: int) -> tuple[int, int]:
    """从声明起始位置扫描，返回 (签名结束偏移, 函数体 '{' 偏移)。

    函数体偏移为 -1 表示该声明没有块体（表达式体 / 抽象声明）。
    关键难点：Kotlin 参数默认值里可以出现 lambda（`= {}`），
    因此只有在**圆括号深度为 0** 时的 '{' 才是函数体起点。
    """
    k = start_abs
    paren = 0
    n = len(clean)
    while k < n:
        c = clean[k]
        if c == "(":
            paren += 1
        elif c == ")":
            paren = max(paren - 1, 0)
        elif c == "{" and paren == 0:
            return k, k
        elif c == "}" and paren == 0:
            # 越界进入上层块，签名到此为止
            return k, -1
        elif c == "=" and paren == 0:
            return k, -1
        k += 1
    return n, -1


def parse_decls(text: str) -> list[Decl]:
    clean = strip_literals_and_comments(text)
    clean_lines = clean.splitlines()
    offs = _line_offsets(clean)

    decls: list[Decl] = []
    pending_annotations: list[str] = []
    i = 0
    while i < len(clean_lines):
        stripped = clean_lines[i].strip()
        if not stripped:
            i += 1
            continue
        if stripped.startswith("@"):
            pending_annotations.append(stripped)
            i += 1
            continue
        if not re.match(r"^(?:(?:public|private|internal|protected|inline|suspend|operator|"
                        r"tailrec|override|open|abstract|actual|expect|data|enum|sealed|"
                        r"annotation|value|const|lateinit|external|noinline|crossinline|"
                        r"vararg|infix)\s+)*(fun|class|object|interface)\s+", stripped):
            pending_annotations = []
            i += 1
            continue

        sig_end, body_abs = _scan_decl(clean, offs[i])
        signature = " ".join(clean[offs[i]:sig_end].split())
        m = DECL_RE.match(stripped) or DECL_RE.match(signature)
        if not m:
            pending_annotations = []
            i += 1
            continue

        name = m.group("name")
        kind = "fun" if re.search(r"\bfun\s+" + re.escape(name) + r"\b", signature) else m.group("kind")
        d = Decl(kind=kind, name=name, line=i + 1, signature=signature,
                 annotations=list(pending_annotations))
        pending_annotations = []

        if body_abs >= 0:
            end_abs = _find_block_end(clean, body_abs)
            if end_abs > 0:
                d.body_start = clean[:body_abs].count("\n") + 1
                d.body_end = clean[:end_abs].count("\n") + 1
                d.calls = _collect_calls(clean_lines, d.body_start, d.body_end)
                decls.append(d)
                # 跳过整个函数体，避免把体内嵌套 lambda/局部 fun 当顶层声明
                i = d.body_end
                continue
        decls.append(d)
        # 无块体：跳到签名结束所在行的下一行
        i = clean[:sig_end].count("\n") + 1
    return decls


CALL_RE = re.compile(r"\b([A-Z][A-Za-z0-9_]*)\s*(?:<[^<>()]*>)?\s*\(")


def _collect_calls(clean_lines: list[str], start_line: int, end_line: int) -> list[tuple[int, str]]:
    """粗粒度收集函数体内的大写开头调用（UI 组件名），带相对缩进深度。"""
    out: list[tuple[int, str]] = []
    depth = 0
    for ln in range(start_line, min(end_line, len(clean_lines))):
        line = clean_lines[ln]
        for m in CALL_RE.finditer(line):
            name = m.group(1)
            if name in UI_SYMBOLS:
                out.append((depth, name))
        depth += line.count("{") - line.count("}")
        depth = max(depth, 0)
    return out


def count_calls(decls: list[Decl]) -> dict[str, int]:
    table: dict[str, int] = {s: 0 for s in UI_SYMBOLS}
    for d in decls:
        for _, name in d.calls:
            table[name] = table.get(name, 0) + 1
    return table


def cmd_decls(decls: list[Decl], path: str) -> None:
    print(f"=== {path} ===")
    for d in decls:
        span = f"{d.line}" if d.body_end < 0 else f"{d.line}-{d.body_end}"
        tag = " @Composable" if d.is_composable else ""
        print(f"  [{span:>10}] {d.kind}<{d.name}>{tag}")


def cmd_compose(decls: list[Decl], path: str) -> None:
    print(f"=== {path} ===")
    for d in decls:
        if d.kind == "fun" and d.is_composable:
            print(f"  {d.line}: {d.signature}")


def cmd_calls(decls: list[Decl], path: str) -> None:
    print(f"=== {path} ===")
    for d in decls:
        if not d.calls:
            continue
        print(f"  -- {d.name} ({d.line}-{d.body_end})")
        for depth, name in d.calls:
            print(f"     {'  ' * depth}{name}")


def cmd_count(decls: list[Decl], path: str) -> None:
    table = count_calls(decls)
    print(f"=== {path} ===")
    for name in UI_SYMBOLS:
        n = table.get(name, 0)
        if n:
            print(f"  {name:26s} {n:4d}")


def cmd_diff(left: list[Decl], right: list[Decl], lpath: str, rpath: str) -> None:
    lt, rt = count_calls(left), count_calls(right)
    print(f"{'symbol':28s} {'KSU':>5s} {'SPR':>5s}  delta")
    print("-" * 52)
    for name in UI_SYMBOLS:
        a, b = lt.get(name, 0), rt.get(name, 0)
        if a or b:
            mark = "  " if a == b else ("! " if abs(a - b) >= 3 else "~ ")
            print(f"{mark}{name:26s} {a:5d} {b:5d}  {b - a:+d}")
    print(f"\nKSU 总调用 {sum(lt.values())} / SPRoot 总调用 {sum(rt.values())}")


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="Kotlin 源文件结构大纲（复刻对比用）")
    ap.add_argument("files", nargs="+", help="Kotlin 文件路径")
    ap.add_argument("--decls-only", action="store_true", help="只列顶层声明")
    ap.add_argument("--calls", action="store_true", help="列出函数体内的 UI 调用（带层级）")
    ap.add_argument("--compose", action="store_true", help="只列 @Composable 函数签名")
    ap.add_argument("--count", action="store_true", help="UI 调用计数表")
    ap.add_argument("--diff", action="store_true", help="对比两个文件的 UI 调用计数（KSU vs SPRoot）")
    args = ap.parse_args(argv)

    parsed: list[tuple[str, list[Decl]]] = []
    for f in args.files:
        try:
            with open(f, "r", encoding="utf-8") as fh:
                text = fh.read()
        except OSError as exc:
            print(f"!! 读取失败 {f}: {exc}", file=sys.stderr)
            continue
        parsed.append((f, parse_decls(text)))

    if args.diff:
        if len(parsed) != 2:
            print("!! --diff 需要恰好两个文件", file=sys.stderr)
            return 2
        cmd_diff(parsed[0][1], parsed[1][1], parsed[0][0], parsed[1][0])
    elif args.compose:
        for path, decls in parsed:
            cmd_compose(decls, path)
    elif args.calls:
        for path, decls in parsed:
            cmd_calls(decls, path)
    elif args.count:
        for path, decls in parsed:
            cmd_count(decls, path)
    else:
        for path, decls in parsed:
            cmd_decls(decls, path)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
