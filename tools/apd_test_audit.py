#!/usr/bin/env python3
"""审计 apd 单元测试，并守住 `cargo test` 在 CI 里真能跑通。

**为什么需要这个脚本**：`.github/workflows/apd.yml` 原先只做 `cargo check` ×2 +
`cargo build --release`，全仓 workflow 里 `cargo test` 零命中 —— 也就是说
`apd/` 下每个 `#[test]` 一次都没在 CI 执行过。断言只在作者本机跑过，之后就
靠"没人动过它"维持可信。这是本仓最贵的静默失效：**测试全绿和测试从没跑过
在 CI 报告里长得一模一样。**

`cargo test` 现已加进 CI（apd.yml 的 "Unit tests (host)" 步）。但**加了不等于
绿**：`cargo test` 跑在 Linux host 上，任何一条真碰硬件/root 的测试都会让它红，
而这类测试恰恰最容易被无意中加进来。本脚本把这件事变成结构化契约：

  1. `device`      —— 真的碰硬件/root（`/dev/loop*`、libc、getprop…），
                     CI 上会失败或行为不可靠，必须显式登记在 `EXPECTED_NON_HOST`。
  2. `android-only`—— 只在 `target_os = "android"` 下编译，host 上不存在。
  3. `host`        —— 纯逻辑：纯函数、临时目录（`Scratch`/`DeployScratch`）、
                     内存 IO、假 lookup 闭包。**这些就是 CI 真正覆盖到的部分。**

`--gate` 做**双向**断言：新加一条碰真机的测试而没登记 → 红；把一条旧测试修成
host 而忘了删登记 → 也红。单向白名单会腐化成"永远绿"，所以反向断言是必须的。

**分类要点（第一版分类器踩过的坑）**：`/data/adb/sproot/key` 这种路径出现在
字符串字面量里时只是**路径运算的输入**（`Path::new("/data/adb/...")` 然后比
`tmp_sibling` 的结果），完全不碰真实文件系统。第一版按整段子串匹配，把 21 个
纯逻辑测试误判成依赖真机 —— 所以现在先剥掉字符串字面量和注释，再在**代码**
里找真实环境调用。第二条坑：`Command::new(` 曾把
`daemon.rs::killed_session_still_returns_collected_output`（跑 `/bin/sh -c
"echo; sleep 60"`）误判成 device，而它正是唯一验证 drain/kill 的测试 ——
`Command::new` 本身不是设备标记，目标程序才是。

用法：
    python tools/apd_test_audit.py                 # 汇总
    python tools/apd_test_audit.py --list host     # 逐条列出可上 CI 的
    python tools/apd_test_audit.py --list device   # 逐条列出依赖真机的
    python tools/apd_test_audit.py --gate          # CI 门禁（双向断言）
"""
from __future__ import annotations

import argparse
import os
import re
import sys

TEST_ATTR = re.compile(r"#\[test\]")
FN_ATTR = re.compile(r"^\s*fn\s+([A-Za-z_][A-Za-z0-9_]*)")
CFG_TEST_MOD = re.compile(r"^\s*#\[cfg\(test\)\]")

# 剥离字符串字面量（含原始串）与注释后，代码里出现这些标识就意味着
# **真的去摸系统**，而不是拿路径字符串做算术。
DEVICE_IDENTIFIERS = [
    "getprop(",
    "setprop(",
    "libc::",
    "android_properties::",
    "prop_rs::",
    "switch_cgroups(",
    "restorecon(",
    "selinux::setcon",
    "xmknod",
    "mknod(",
    "chcon(",
    "setfattr",
    "loop_device_available(",
    "attach_loop(",
    "/dev/loop",
    "/dev/block",
]

# 只在 android target 下编译（CI 的 host job 里根本不存在）
ANDROID_CFG = re.compile(r'cfg\(\s*target_os\s*=\s*"android"\s*\)')
LINUX_OR_ANDROID_CFG = re.compile(r'cfg\(\s*any\([^)]*target_os\s*=\s*"linux"')


def strip_literals_and_comments(src: str) -> str:
    """把 Rust 的字符串字面量、字符字面量、注释替换成空白。

    只求"代码标识符还能被 grep 到"，不求保留行结构 —— 半桶水的词法分析，
    但足以把 `Path::new("/data/adb/...")` 里的路径从判断中排除掉。
    生命周期 `&'static` 必须特判，否则会被当成字符字面量的开头。
    """
    out: list[str] = []
    i = 0
    n = len(src)
    while i < n:
        ch = src[i]
        # 行注释
        if ch == "/" and i + 1 < n and src[i + 1] == "/":
            while i < n and src[i] != "\n":
                i += 1
            continue
        # 块注释
        if ch == "/" and i + 1 < n and src[i + 1] == "*":
            i += 2
            while i + 1 < n and not (src[i] == "*" and src[i + 1] == "/"):
                i += 1
            i += 2
            continue
        # 普通字符串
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
            out.append(" ")
            continue
        # 字符字面量：'x' 或 '\n'；生命周期 'static 不在此列
        if ch == "'":
            if i + 2 < n and src[i + 1] == "\\":
                j = i + 2
                while j < n and src[j] != "'":
                    j += 1
                if j < n:
                    i = j + 1
                    out.append(" ")
                    continue
            if i + 2 < n and src[i + 2] == "'":
                i += 3
                out.append(" ")
                continue
            # 生命周期，原样跳过
            out.append(ch)
            i += 1
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def find_files(root: str) -> list[str]:
    out = []
    for rel in (("apd", "src"), ("apd", "tests")):
        base = os.path.join(root, *rel)
        if not os.path.isdir(base):
            continue
        for dirpath, _dirnames, filenames in os.walk(base):
            for name in filenames:
                if name.endswith(".rs"):
                    out.append(os.path.join(dirpath, name))
    return sorted(out)


def split_tests(path: str) -> list[dict]:
    """从源文件里抠出每个 `#[test]` 及其函数体文本。"""
    with open(path, encoding="utf-8") as fh:
        lines = fh.read().splitlines()

    tests: list[dict] = []
    in_tests_mod = False
    for i, line in enumerate(lines):
        if CFG_TEST_MOD.match(line):
            in_tests_mod = True
        if not in_tests_mod:
            continue
        if not TEST_ATTR.search(line):
            continue
        name = None
        start = i
        for j in range(i, min(i + 5, len(lines))):
            m = FN_ATTR.match(lines[j])
            if m:
                name = m.group(1)
                start = j
                break
        if name is None:
            continue
        depth = 0
        seen_open = False
        body: list[str] = []
        for j in range(start, len(lines)):
            ln = lines[j]
            body.append(ln)
            depth += ln.count("{") - ln.count("}")
            if "{" in ln:
                seen_open = True
            if seen_open and depth <= 0:
                break
        tests.append({"file": path, "line": i + 1, "name": name, "body": "\n".join(body)})
    return tests


def classify(test: dict) -> tuple[str, str]:
    code = strip_literals_and_comments(test["body"])
    for marker in DEVICE_IDENTIFIERS:
        if marker in code:
            return "device", marker
    if ANDROID_CFG.search(code):
        return "android-only", "cfg(target_os=android)"
    return "host", ""


# ---------------------------------------------------------------------------
# --gate：`cargo test` 已经进了 CI（apd.yml 的 "Unit tests (host)" 步），所以
# "哪些测试在 host 上跑不了"从"一份观察"变成了"一份负债"。凡是不能在 CI 上跑
# 的测试，都必须在这里**显式登记**并写明为什么 —— 新加一条碰真机的测试而忘了
# 登记，本门禁就红；把一条测试从 device 修成 host 而忘了删登记，本门禁也红
# （反向断言，防止清单腐化成"永远绿的白名单"）。
# ---------------------------------------------------------------------------
EXPECTED_NON_HOST: dict[str, str] = {
    "apd/src/deploy.rs::avb_probe_works_on_a_real_block_device": (
        "需要真实块设备：用 loop device 挂一个合成 AVB 镜像，因为生产代码读的是 "
        "block device（st_size=0）而测试若只写普通文件就永远测不到"
        "「len < AVB_FOOTER_SIZE 恒成立」这个曾把 avb_ok 变成不可达的 bug。"
        "CI 无 /dev/loop*，测试会 eprintln!(\"SKIP … NOT covered\") 后返回 —— "
        "是「未覆盖」，不是「通过」。"
    ),
}


def gate(all_tests: list[dict], root: str, quiet: bool = False) -> int:
    """非 host 测试必须与 EXPECTED_NON_HOST 精确相等（双向）。"""
    actual: dict[str, str] = {}
    for test in all_tests:
        kind, why = classify(test)
        if kind == "host":
            continue
        rel = os.path.relpath(test["file"], root).replace(os.sep, "/")
        actual["%s::%s" % (rel, test["name"])] = "%s (%s)" % (kind, why)

    unregistered = sorted(set(actual) - set(EXPECTED_NON_HOST))
    stale = sorted(set(EXPECTED_NON_HOST) - set(actual))
    problems = 0

    def say(msg: str = "") -> None:
        if not quiet:
            print(msg)

    say("apd `cargo test` 覆盖门禁")
    say("  登记的非 host 测试：%d 条；实际扫到：%d 条" % (len(EXPECTED_NON_HOST), len(actual)))
    say("")
    for key in unregistered:
        say("  [FAIL] 未登记：%s  ← %s" % (key, actual[key]))
        say("         这条测试在 Linux CI 上跑不了，但 EXPECTED_NON_HOST 里没有它 ——")
        say("         要么把它改成不碰真机（首选），要么在 EXPECTED_NON_HOST 登记理由。")
        problems += 1
    for key in stale:
        say("  [FAIL] 登记已过期：%s" % key)
        say("         它现在能在 host 上跑了（或已被删/改名），请从 EXPECTED_NON_HOST 删掉。")
        problems += 1

    if not problems:
        for key in sorted(EXPECTED_NON_HOST):
            say("  [ok] %s  ← %s" % (key, EXPECTED_NON_HOST[key].split("。")[0]))

    say("")
    if problems:
        say("RESULT: FAIL（%d 个问题）" % problems)
        return 1
    say("RESULT: PASS（%d 条测试，除登记在案的 %d 条外全部可在 host 上跑）"
        % (len(all_tests), len(EXPECTED_NON_HOST)))
    return 0


def self_test() -> int:
    """证明 `--gate` 不是"永远绿"的空门禁。

    门禁的红必须来自**真实扫描结果与清单的差异**，而不是某个写死的常量。
    这里构造两个假测试列表，直接喂给 `gate()`：
      * 一条未登记的 device 测试 → 必须红（证明"新加碰真机的测试"会被抓）；
      * 一条把已登记测试从列表里拿掉 → 必须红（证明清单不会腐烂成白名单）。
    """
    problems = 0
    tmp = os.path.abspath(".")

    fake_device = {
        "file": os.path.join(tmp, "apd", "src", "deploy.rs"),
        "line": 1,
        "name": "avb_probe_works_on_a_real_block_device",
        "body": 'fn f() { if loop_device_available() { attach_loop(); } }',
    }
    fake_stranger = {
        "file": os.path.join(tmp, "apd", "src", "module.rs"),
        "line": 2,
        "name": "brand_new_test_that_touches_the_device",
        "body": "fn f() { let p = getprop(\"sys.boot_completed\"); }",
    }
    fake_host = {
        "file": os.path.join(tmp, "apd", "src", "module.rs"),
        "line": 3,
        "name": "pure_logic",
        "body": 'fn f() { assert_eq!(validate_module_id("ok"), true); }',
    }

    # 1. 只有已登记的那条 device 测试 → 必须绿
    code = gate([fake_device, fake_host], tmp, quiet=True)
    print("[1] 只含已登记 device 测试 → exit=%d（期望 0）" % code)
    if code != 0:
        problems += 1

    # 2. 多一条未登记的 device 测试 → 必须红
    code = gate([fake_device, fake_stranger, fake_host], tmp, quiet=True)
    print("[2] 含未登记 device 测试 → exit=%d（期望 1）" % code)
    if code != 1:
        problems += 1

    # 3. 清单里有、扫描结果里没有 → 必须红（防白名单腐化）
    code = gate([fake_host], tmp, quiet=True)
    print("[3] 登记项已消失 → exit=%d（期望 1）" % code)
    if code != 1:
        problems += 1

    # 4. 分类器本身：字面量里的设备路径不算碰系统
    kind, _why = classify(
        {"body": 'fn f() { let p = Path::new("/data/adb/sproot/key"); assert!(p.ends_with("key")); }'}
    )
    print('[4] 纯路径运算（字面量含 /data/adb）→ 分类=%s（期望 host）' % kind)
    if kind != "host":
        problems += 1

    # 5. 分类器本身：真的 getprop 必须判 device
    kind, _why = classify({"body": 'fn f() { let p = getprop("sys.boot_completed"); }'})
    print("[5] 调 getprop(...) → 分类=%s（期望 device）" % kind)
    if kind != "device":
        problems += 1

    print("")
    if problems:
        print("RESULT: SELF-TEST FAIL（%d 个问题）" % problems)
        return 1
    print("RESULT: SELF-TEST PASS（门禁会红、清单会双向校验、分类器不误判）")
    return 0


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="审计 apd 单测能否在 CI（Linux host）跑")
    ap.add_argument("--root", default=".", help="仓库根（默认当前目录）")
    ap.add_argument("--list", choices=("host", "device", "android-only"), help="逐条列出指定分类")
    ap.add_argument("--verbose", action="store_true", help="汇总时也打印每条原因")
    ap.add_argument("--gate", action="store_true", help="作为 CI 门禁：非 host 测试必须与 EXPECTED_NON_HOST 精确相等")
    ap.add_argument("--self-test", action="store_true", help="自检：证明 --gate 会红、分类器不误判")
    args = ap.parse_args(argv)

    if args.self_test:
        return self_test()

    root = os.path.abspath(args.root)
    files = find_files(root)
    if not files:
        print("::error::找不到 apd/src 或 apd/tests")
        return 2

    all_tests: list[dict] = []
    for path in files:
        all_tests.extend(split_tests(path))
    if not all_tests:
        print("::error::一个 #[test] 也没找到（解析器坏了？）")
        return 2

    buckets: dict[str, list[tuple[dict, str]]] = {"host": [], "device": [], "android-only": []}
    for test in all_tests:
        kind, why = classify(test)
        buckets[kind].append((test, why))

    if args.gate:
        return gate(all_tests, root)

    if args.list:
        rows = buckets[args.list]
        for test, why in rows:
            rel = os.path.relpath(test["file"], root).replace(os.sep, "/")
            suffix = "  ← %s" % why if why else ""
            print("%s:%d  %s%s" % (rel, test["line"], test["name"], suffix))
        print("— 共 %d 条" % len(rows))
        return 0

    total = len(all_tests)
    print("apd 单测审计（%d 个文件，%d 个 #[test]）" % (len(files), total))
    print("")
    per_file: dict[str, dict[str, int]] = {}
    for kind, rows in buckets.items():
        for test, _why in rows:
            key = os.path.relpath(test["file"], root).replace(os.sep, "/")
            per_file.setdefault(key, {"host": 0, "device": 0, "android-only": 0})
            per_file[key][kind] += 1
    print("%-34s %6s %6s %8s" % ("文件", "host", "device", "android"))
    for key in sorted(per_file):
        c = per_file[key]
        print("%-34s %6d %6d %8d" % (key, c["host"], c["device"], c["android-only"]))
    print("")
    for kind in ("host", "device", "android-only"):
        n = len(buckets[kind])
        print("  %-13s %3d  (%d%%)" % (kind, n, round(100 * n / total)))
        if args.verbose:
            for test, why in buckets[kind]:
                rel = os.path.relpath(test["file"], root).replace(os.sep, "/")
                print("      %s:%d %s%s" % (rel, test["line"], test["name"], ("  ← " + why) if why else ""))
    print("")
    print(
        "结论：%d/%d 可在 Linux host 跑，%d 条依赖真机/root，%d 条只在 android target 下编译。"
        % (len(buckets["host"]), total, len(buckets["device"]), len(buckets["android-only"]))
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
