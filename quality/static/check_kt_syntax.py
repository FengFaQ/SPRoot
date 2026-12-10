#!/usr/bin/env python3
"""Kotlin 源码语法自检（推前自检 #1）—— 字符串/三引号/括号配对。

背景：真实事故 run 42636829029 —— Kotlin 字符串模板里裸写双引号
    VerifyResult(true, "$RCFILE 与 "$IMPORT_LINE" 均 ...")   # 内层引号提前终止字符串
在 CI（唯一构建源）里才暴露，浪费了一轮 4–5 分钟反馈周期。本脚本用零依赖的
词法扫描提前发现这类问题（不替代编译器，只拦"低级但高频"的语法错误）。

检查项：
  1. 普通字符串 / 字符字面量 / 三引号字符串 是否闭合；
  2. `()` `[]` `{}` 是否配对（忽略字符串、注释内的括号）；
  3. 块注释是否闭合（**按 Kotlin 嵌套语义**：注释里的 `/*` 会再开一层——KDoc 里写
     `/data/adb/*` 或 ``扫 `apd/**` `` 这类路径就会踩到，真实事故 run 42809437255 与
     run 48479158002）。注意这条检查曾经**自己是坏的**：进入块注释时没有把深度置 1，
     于是 KDoc 的 `/**` 只算"进入注释"，正文里的 `/**` 算第 1 层，结尾 `*/` 减到 0 →
     检查器认为闭合，编译器却认为整个文件剩余部分都在注释里。已修，并补了自检用例
     （见 `--self-test` 的第一条）。
  4. **字符串字面量后紧跟标识符/`$`**（= 极可能漏转义的嵌套双引号）：
     `"$A 与 "$B" 均在"` 在词法上被切成 3 个字符串，括号/引号都是平衡的，
     编译器才会报 "unexpected token"。本检查专门拦这一类（真实事故形态）。

用法：
    python3 quality/static/check_kt_syntax.py [--root app/src/main/java]
    python3 quality/static/check_kt_syntax.py --self-test
退出码：0 = 通过；1 = 发现问题（逐条打印 file:line）。
"""
import argparse
import os
import sys

DEFAULT_ROOT = "app/src/main/java"


def check_file(path):
    src = open(path, encoding="utf-8").read()
    n = len(src)
    i = 0
    line = 1
    stack = []
    problems = []
    in_triple = in_str = in_char = in_line_comment = in_block_comment = False
    block_depth = 0
    while i < n:
        c = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if c == "\n":
            in_line_comment = False
            line += 1
            i += 1
            continue
        if in_line_comment:
            i += 1
            continue
        if in_block_comment:
            if c == "/" and nxt == "*":
                block_depth += 1
                i += 2
                continue
            if c == "*" and nxt == "/":
                block_depth -= 1
                if block_depth <= 0:
                    in_block_comment = False
                    block_depth = 0
                i += 2
                continue
            i += 1
            continue
        if in_triple:
            if src.startswith('"""', i):
                in_triple = False
                i += 3
                continue
            i += 1
            continue
        if in_str:
            if c == "\\":
                i += 2
                continue
            if c == "$" and nxt == "{":
                # Kotlin 字符串模板 `${ ... }` 内部允许嵌套字符串/花括号（合法语法），
                # 必须整体跳过，否则会被误判成"字符串提前闭合"（AuthRepository 的
                # `${fields["uid"] ?: "?"}` 就是这种合法形态）。
                depth = 1
                i += 2
                while i < n and depth > 0:
                    ch = src[i]
                    ch_next = src[i + 1] if i + 1 < n else ""
                    if ch == "\\":
                        i += 2
                        continue
                    if ch == '"':
                        i += 1
                        while i < n:
                            if src[i] == "\\":
                                i += 2
                                continue
                            if src[i] == '"':
                                i += 1
                                break
                            i += 1
                        continue
                    if ch == "{":
                        depth += 1
                    elif ch == "}":
                        depth -= 1
                    i += 1
                continue
            if c == '"':
                in_str = False
                # 真实事故形态：字符串闭合后**紧邻** `$` 或标识符（无运算符），
                # 说明内层双引号没转义（`"$A 与 "$B" 均"` 会被切成 3 段）。
                follow = src[i + 1] if i + 1 < n else ""
                # 只认 ASCII 标识符/`$`：Kotlin 字符串模板里允许嵌套字符串
                # （`"…${x ?: "默认值"}"`），中文紧邻是模板常见形态，不能误报。
                if follow == "$" or follow == "_" or (follow.isascii() and follow.isalpha()):
                    problems.append(
                        (line, "string literal immediately followed by %r "
                               "(unescaped nested quote? write \" or omit quotes)" % follow)
                    )
            i += 1
            continue
        if in_char:
            if c == "\\":
                i += 2
                continue
            if c == "'":
                in_char = False
            i += 1
            continue
        if c == "/" and nxt == "/":
            in_line_comment = True
            i += 2
            continue
        if c == "/" and nxt == "*":
            in_block_comment = True
            # 真实事故（2026-12-10，run 48479158002）：这里原本**没有**把深度置 1，
            # 于是 KDoc 开头的 `/**` 只被当成"进入注释、深度 0"。KDoc 正文里写一句
            # ``扫 `apd/**` 零命中`` 会再开一层（深度 1），结尾那个 `*/` 把深度减回 0
            # —— 检查器认为注释正常收尾，而编译器认为 `/**` 还在开、`apd/**` 开到第 2
            # 层、`*/` 只关到第 1 层，**整个文件的剩余部分都在注释里**，报
            # `Syntax error: Unclosed comment.`。ci-static 当时是绿的，编译才红。
            # 深度必须从 1 起步，才能与 Kotlin 的嵌套注释语义一致。
            block_depth = 1
            i += 2
            continue
        if src.startswith('"""', i):
            in_triple = True
            i += 3
            continue
        if c == '"':
            in_str = True
            i += 1
            continue
        if c == "'":
            # 字符字面量（'x' / '\n'）；Kotlin 的标签 'label@' 不会以 ' 结尾于 2 字符内
            j = i + 1
            closed = False
            steps = 0
            while j < n and steps < 3:
                if src[j] == "\\":
                    j += 2
                    continue
                if src[j] == "'":
                    closed = True
                    break
                if src[j] == "\n":
                    break
                j += 1
                steps += 1
            if closed:
                i = j + 1
                continue
            i += 1
            continue
        if c in "([{":
            stack.append((c, line))
        elif c in ")]}":
            pairs = {")": "(", "]": "[", "}": "{"}
            if not stack:
                problems.append((line, "unexpected closing '%s'" % c))
            else:
                top, opened_line = stack.pop()
                if top != pairs[c]:
                    problems.append(
                        (line, "'%s' closes '%s' opened at line %d" % (c, top, opened_line))
                    )
        i += 1
    if in_triple:
        problems.append((line, "unterminated triple-quoted string"))
    if in_str:
        problems.append((line, "unterminated string literal"))
    if in_block_comment:
        problems.append((line, "unterminated block comment"))
    if stack:
        problems.append((line, "%d unclosed bracket(s), innermost %r" % (len(stack), stack[-1])))
    return problems


def _check_source(src):
    """把一段源码字符串当作临时 .kt 文件交给 `check_file`，返回 problems。"""
    import tempfile

    fd, path = tempfile.mkstemp(suffix=".kt")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            fh.write(src)
        return check_file(path)
    finally:
        os.unlink(path)


# 自检用例：(名字, 源码, 期望是否有问题)
SELF_TEST_CASES = [
    (
        "Kotlin 注释可嵌套：KDoc 里写 `apd/**` 会再开一层",
        "package x\n\n/**\n * 扫 `apd/**` 零命中。\n */\nobject A\n",
        True,
    ),
    (
        "正常 KDoc 收尾",
        "package x\n\n/**\n * 正常注释。\n */\nobject A\n",
        False,
    ),
    (
        "行注释里的 /* 不生效",
        "package x\n\n// 扫 apd/** 零命中\nobject A\n",
        False,
    ),
    (
        "漏转义的嵌套双引号",
        'package x\n\nval s = "$A 与 "$B" 均"\n',
        True,
    ),
    (
        "合法的 ${...} 模板里嵌字符串",
        'package x\n\nval s = "${fields["uid"] ?: "?"}"\n',
        False,
    ),
    (
        "括号不配对",
        "package x\n\nfun f() {\n    g(\n}\n",
        True,
    ),
    (
        "三引号未闭合",
        'package x\n\nval s = """abc\n',
        True,
    ),
]


def self_test():
    print("check_kt_syntax --self-test：%d 个用例" % len(SELF_TEST_CASES))
    failed = 0
    for name, src, want_bad in SELF_TEST_CASES:
        problems = _check_source(src)
        got_bad = bool(problems)
        ok = got_bad == want_bad
        if not ok:
            failed += 1
        print(
            "  %-52s 期望%s  %s%s"
            % (
                name,
                "有问题" if want_bad else "干净",
                "OK" if ok else "**FAIL**",
                "" if ok else "  实际=%r" % (problems,),
            )
        )
    print(
        "汇总：%d 个用例，%d 个不符合预期"
        % (len(SELF_TEST_CASES), failed)
    )
    if failed:
        print("RESULT: SELF-TEST FAIL")
        return 1
    print("RESULT: SELF-TEST PASS（正样本干净、坏样本各自被抓）")
    return 0


def main():
    ap = argparse.ArgumentParser(description="Kotlin 字符串/括号配对自检")
    ap.add_argument("--root", default=DEFAULT_ROOT, help="扫描根目录（默认 app/src/main/java）")
    ap.add_argument("--self-test", action="store_true", help="只跑内置用例（证明检查器会红也会绿）")
    args = ap.parse_args()
    if args.self_test:
        return self_test()
    if not os.path.isdir(args.root):
        print("::error::扫描目录不存在：%s" % args.root)
        return 1
    total = 0
    bad = 0
    for dirpath, _dirs, files in os.walk(args.root):
        for name in files:
            if not name.endswith(".kt"):
                continue
            total += 1
            path = os.path.join(dirpath, name)
            for line, msg in check_file(path):
                bad += 1
                print("%s:%d: %s" % (path, line, msg))
    print("check_kt_syntax: %d Kotlin file(s), %d problem(s)" % (total, bad))
    return 0 if bad == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
