#!/usr/bin/env python3
"""kt_refs.py —— 在 Kotlin 源码树里查「某个符号被谁引用了」。

为什么需要它：重构（删死代码、迁函数、改签名）前必须先确认调用点，
否则删掉一个「看起来没人用」的函数会让 CI 编译失败。PowerShell 的
`Select-String -Path 'a/**/*.kt'` 在 Windows 上不通配递归目录，`grep -r`
又不受本仓库工具链约束，所以单独写一个。

用法：
  python tools/kt_refs.py maskSecret
  python tools/kt_refs.py copyToClipboard formatTime     # 多个符号一起查
  python tools/kt_refs.py --path app/src/main/java/com/sproot/manager/ui maskSecret
  python tools/kt_refs.py --decl-only maskSecret         # 只看声明点
  python tools/kt_refs.py --ref-only maskSecret          # 只看引用点（排除声明）
  python tools/kt_refs.py --summary maskSecret           # 每个符号一行计数

退出码：只要有任一符号在 --ref-only 模式下 0 引用，返回 1（便于脚本判断「能不能删」）。
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from ktlib import kotlin_files, read_text, rel, repo_root  # noqa: E402

# 声明点的形态：fun / val / var / class / object / const val……
DECL_PATTERNS = (
    r"\bfun\s+(?:<[^>]*>\s*)?(?:\w+\.)?{name}\s*\(",
    r"\b(?:val|var)\s+{name}\b",
    r"\b(?:class|object|interface|enum\s+class|data\s+class|typealias)\s+{name}\b",
    r"\bconst\s+val\s+{name}\b",
)


def strip_literals(text: str) -> str:
    """把注释与字符串内容替换成空格（保留换行与字符偏移）。

    不做这一步的话，`Text("已复制$label")` 这类文案里的单词会被当成引用，
    查引用时会误报。实现是手写词法扫描：状态机只在 代码 / 行注释 / 块注释 /
    普通串 / 三引号串 之间切换，不追求完整的 Kotlin 词法。
    """
    out = []
    i, n = 0, len(text)
    while i < n:
        c = text[i]
        two = text[i:i + 2]
        three = text[i:i + 3]
        if two == "//":
            j = text.find("\n", i)
            j = n if j < 0 else j
            out.append(" " * (j - i))
            i = j
        elif two == "/*":
            j = text.find("*/", i + 2)
            j = n if j < 0 else j + 2
            out.append("".join("\n" if ch == "\n" else " " for ch in text[i:j]))
            i = j
        elif three == '"""':
            j = text.find('"""', i + 3)
            j = n if j < 0 else j + 3
            out.append("".join("\n" if ch == "\n" else " " for ch in text[i:j]))
            i = j
        elif c == '"':
            j = i + 1
            while j < n:
                if text[j] == "\\":
                    j += 2
                    continue
                if text[j] == '"' or text[j] == "\n":
                    j += 1
                    break
                j += 1
            out.append("".join("\n" if ch == "\n" else " " for ch in text[i:j]))
            i = j
        elif c == "'":
            j = i + 1
            while j < n and text[j] != "'" and text[j] != "\n":
                j += 2 if text[j] == "\\" else 1
            j = min(j + 1, n)
            out.append(" " * (j - i))
            i = j
        else:
            out.append(c)
            i += 1
    return "".join(out)


def classify(line: str, name: str) -> str:
    """判断某一行是这个符号的「声明」还是「引用」。"""
    for pat in DECL_PATTERNS:
        if re.search(pat.format(name=re.escape(name)), line):
            return "decl"
    return "ref"


def scan(files: list[Path], names: list[str], root: Path) -> dict[str, list[tuple[str, int, str, str]]]:
    """返回 {符号: [(相对路径, 行号, decl|ref, 行内容)]}。"""
    # 只排除「标识符中间」的情形（`myXxx`），不排除扩展/成员调用的 `.xxx`
    word_res = {n: re.compile(r"(?<![\w])" + re.escape(n) + r"\b") for n in names}
    result: dict[str, list[tuple[str, int, str, str]]] = {n: [] for n in names}
    for path in files:
        try:
            raw = read_text(path)
        except Exception:
            continue
        clean = strip_literals(raw)
        clean_lines = clean.splitlines()
        raw_lines = raw.splitlines()
        for idx, clean_line in enumerate(clean_lines):
            raw_line = raw_lines[idx] if idx < len(raw_lines) else ""
            for name in names:
                if not word_res[name].search(clean_line):
                    continue
                kind = classify(clean_line, name)
                result[name].append((rel(path), idx + 1, kind, raw_line.strip()))
    return result


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(
        description="查 Kotlin 符号的声明/引用点",
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    ap.add_argument("symbols", nargs="+", help="要查的符号名（精确匹配标识符）")
    ap.add_argument("--path", default="app/src/main/java", help="搜索根目录（默认 app/src/main/java）")
    ap.add_argument("--decl-only", action="store_true", help="只显示声明点")
    ap.add_argument("--ref-only", action="store_true", help="只显示引用点")
    ap.add_argument("--summary", action="store_true", help="每个符号只输出一行计数")
    args = ap.parse_args(argv)

    root = repo_root()
    base = Path(args.path)
    if not base.is_absolute():
        base = root / base
    files = kotlin_files(base) if base.is_dir() else [base]
    if not files:
        print(f"没有找到 .kt 文件：{base}", file=sys.stderr)
        return 2

    result = scan(files, args.symbols, root)

    empty_refs: list[str] = []
    for name in args.symbols:
        hits = result[name]
        decls = [h for h in hits if h[2] == "decl"]
        refs = [h for h in hits if h[2] == "ref"]
        shown = hits
        if args.decl_only:
            shown = decls
        elif args.ref_only:
            shown = refs
            if not refs:
                empty_refs.append(name)
        if args.summary:
            print(f"{name}: 声明 {len(decls)} 处，引用 {len(refs)} 处")
            continue
        print(f"\n== {name} ==  声明 {len(decls)} 处 / 引用 {len(refs)} 处")
        if not shown:
            print("  （无匹配）")
            continue
        for path_s, line_no, kind, text in shown:
            mark = "DECL" if kind == "decl" else "ref "
            print(f"  {mark} {path_s}:{line_no}  {text}")

    if empty_refs:
        print(f"\n[零引用，可安全删除] {', '.join(empty_refs)}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
