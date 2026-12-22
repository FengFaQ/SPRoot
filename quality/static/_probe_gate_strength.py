#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""对无 --self-test 的门禁做**外部负样本验证**。

背景：check_kt_syntax / check_kt_signatures / check_kt_imports /
check_error_codes / check_builtin_assets 这 5 个门禁自身没有 --self-test。
按项目铁律「新增断言必须先用负样本证明它会 FAIL」，本脚本在**不改被检对象**的
前提下，构造坏输入验证它们确实会红。

check_licenses.py 于 2026-12-10 补了 --self-test（LF/CRLF 两种检出 + 三项负样本），
此处仍保留它的「仓库根缺 LICENSE」用例：该用例走 --repo-root 指向临时目录，
验证的是"外部调用形态"也能变红，与内置自检不重复。

★ 本脚本自己踩过两个"假绿"坑（都已修，留作教训）：
  1. **exit 2 ≠ 变红**：曾把 --repo-root 传给只认 --root / --doc 的门禁，argparse
     报错退 2，被 `code != 0` 当成"坏样本成功变红" → 两个用例假绿。
     现在 exit 2 一律判该用例失败（可能是探针传参错误，也可能是环境错误）。
  2. **编码不匹配会让 must_contain 永远不命中**：门禁文案是中文，Windows 下子进程
     默认用 GBK 写 stdout，父进程按 utf-8 解码 → 中文断言串对不上，正/负样本都会
     误判。现在子进程强制 `PYTHONUTF8=1` + `-X utf8`。

做法：全部在临时目录里造夹具，绝不触碰仓库工作区。
"""
import os
import shutil
import subprocess
import sys
import tempfile

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
Q = os.path.join(REPO, "quality", "static")


def run(script, *args, cwd=None):
    """跑门禁，返回 (exit_code, stdout+stderr)。

    子进程一律强制 UTF-8 输出：门禁文案是中文，Windows 下 Python 默认按 cp936(GBK)
    编码 stdout，而本脚本按 utf-8 解码 → must_contain 的中文串永远匹配不上，
    会误判成"门禁没红"（2026-12-10 实测踩到）。
    """
    env = dict(os.environ)
    env["PYTHONIOENCODING"] = "utf-8"
    env["PYTHONUTF8"] = "1"
    p = subprocess.run(
        [sys.executable, "-X", "utf8", os.path.join(Q, script)] + list(args),
        capture_output=True, text=True, cwd=cwd or REPO, encoding="utf-8",
        errors="replace", env=env,
    )
    return p.returncode, (p.stdout or "") + (p.stderr or "")


def case(title, script, args, expect_fail, cwd=None, must_contain=None):
    code, out = run(script, *args, cwd=cwd)
    # exit 2 = argparse 用法错误或环境错误 —— 那**不是**"门禁如期变红"，是探针自己
    # 参数传错了。本脚本曾把 --repo-root 传给只认 --root / --doc 的门禁：
    # argparse 退 2，被 code != 0 当成"坏样本成功变红"，于是两个用例是假绿
    # （2026-12-10 抓到）。凡 exit 2 一律判该用例失败，并要求显式修参数。
    if code == 2:
        print("  %-58s exit=%-3d 期望%s  %s" % (
            title, code, "非0" if expect_fail else "0",
            "**FAIL（探针传参错误：exit=2 是用法/环境错误，不是门禁断言变红）**"))
        print("    输出片段：%s" % out.strip().replace("\n", " | ")[:220])
        return False
    got_fail = code != 0
    ok = got_fail == expect_fail
    if ok and must_contain:
        ok = must_contain in out
    print("  %-58s exit=%-3d 期望%s  %s" % (
        title, code,
        "非0" if expect_fail else "0",
        "OK" if ok else "**FAIL**",
    ))
    if not ok:
        print("    输出片段：%s" % out.strip().replace("\n", " | ")[:220])
    return ok


def main():
    results = []
    tmp = tempfile.mkdtemp(prefix="gatecheck-")
    try:
        # ── check_kt_syntax：括号未闭合 / 字符串未终止 ──────────────────
        d = os.path.join(tmp, "syn1"); os.makedirs(d)
        open(os.path.join(d, "Bad.kt"), "w", encoding="utf-8").write(
            "package x\nfun f() {\n    if (true) {\n        println(1)\n}\n")
        results.append(case("kt_syntax 负样本：未闭合括号", "check_kt_syntax.py",
                            ["--root", d], True, must_contain="unclosed"))

        d = os.path.join(tmp, "syn2"); os.makedirs(d)
        open(os.path.join(d, "Bad.kt"), "w", encoding="utf-8").write(
            'package x\nfun f() {\n    val s = "abc\n}\n')
        results.append(case("kt_syntax 负样本：字符串未终止", "check_kt_syntax.py",
                            ["--root", d], True, must_contain="unterminated"))

        d = os.path.join(tmp, "syn3"); os.makedirs(d)
        open(os.path.join(d, "Ok.kt"), "w", encoding="utf-8").write(
            "package x\nfun f() {\n    val s = \"abc\"\n    println(s)\n}\n")
        results.append(case("kt_syntax 正样本：合法文件", "check_kt_syntax.py",
                            ["--root", d], False))

        # ── check_kt_imports：用了别包定义却没 import ───────────────────
        # 注意：该门禁只把**首字母大写**的顶层 `fun Xxx(` 视为跨包可见定义
        # （小写视为包内私有/扩展），所以夹具必须用大写开头才具代表性。
        d = os.path.join(tmp, "imp"); os.makedirs(d)
        open(os.path.join(d, "A.kt"), "w", encoding="utf-8").write(
            "package aaa\nfun HelperFunction(): Int = 1\n")
        open(os.path.join(d, "B.kt"), "w", encoding="utf-8").write(
            "package bbb\nfun useIt() {\n    val x = HelperFunction()\n}\n")
        results.append(case("kt_imports 负样本：跨包缺 import（大写定义）",
                            "check_kt_imports.py", ["--root", d], True,
                            must_contain="HelperFunction"))

        # 反向：显式 import 后应当放行
        d = os.path.join(tmp, "imp2"); os.makedirs(d)
        open(os.path.join(d, "A.kt"), "w", encoding="utf-8").write(
            "package aaa\nfun HelperFunction(): Int = 1\n")
        open(os.path.join(d, "B.kt"), "w", encoding="utf-8").write(
            "package bbb\nimport aaa.HelperFunction\n"
            "fun useIt() {\n    val x = HelperFunction()\n}\n")
        results.append(case("kt_imports 正样本：已显式 import",
                            "check_kt_imports.py", ["--root", d], False))
        # ── check_kt_signatures：具名参数与定义不符 ─────────────────────
        d = os.path.join(tmp, "sig"); os.makedirs(d)
        open(os.path.join(d, "S.kt"), "w", encoding="utf-8").write(
            "package s\n"
            "fun target(alpha: Int, beta: Int) {}\n"
            "fun caller() {\n"
            "    target(alpha = 1, gamma = 2)\n"
            "}\n")
        results.append(case("kt_signatures 负样本：不存在的具名参数", "check_kt_signatures.py",
                            ["--root", d], True, must_contain="gamma"))

        # ── check_licenses：缺 LICENSE / 篡改上游文件 ───────────────────
        # 该门禁的参数名是 --repo-root（其余门禁多用 --root，别混）
        d = os.path.join(tmp, "lic"); os.makedirs(d)
        results.append(case("licenses 负样本：仓库根缺 LICENSE", "check_licenses.py",
                            ["--repo-root", d], True, must_contain="LICENSE"))

        # ── check_error_codes：文档缺必需码 ─────────────────────────────
        # 该门禁**没有** --root，只能逐路径传 --doc / --models / --apd。
        # §6.1 段必须真实存在（否则走的是"文档里找不到 §6.1"这条分支，
        # 与"表在但缺码"是两个不同的断言，不能混作一谈）。
        d = os.path.join(tmp, "ec")
        os.makedirs(d)
        doc = os.path.join(d, "doc.md")
        models = os.path.join(d, "Models.kt")
        apdc = os.path.join(d, "ApdClient.kt")
        open(doc, "w", encoding="utf-8").write(
            "## 6. 错误与日志设计\n\n### 6.1 G-04 映射\n\n"
            "| 来源 | 码 | 文案 |\n|---|---|---|\n"
            "| 引擎 | 101 | 不支持的镜像格式 |\n")
        open(models, "w", encoding="utf-8").write("package x\n// 空\n")
        open(apdc, "w", encoding="utf-8").write("package x\n// 空\n")
        results.append(case("error_codes 负样本：§6.1 表在但缺必需码",
                            "check_error_codes.py",
                            ["--doc", doc, "--models", models, "--apd", apdc],
                            True, must_contain="EC1"))

        # ── check_builtin_assets：manifest 哈希漂移 ─────────────────────
        # 参数名是 --root（该脚本按 root 拼 app/builtin-components.json）。
        # 该门禁 2026-12-10 起自带 --self-test（16 个坏样本，含清单↔磁盘↔Kotlin
        # 三方比对 + zip 内部描述校验），此处保留**外部调用形态**的用例：验证换个
        # --root 指向别处时门禁照样能红/能绿，与内置自检不重复。
        # 夹具必须随门禁一起长：少字段会让它在 [field] 上先红、载荷不是真 zip 会让
        # 它在 [zip:corrupt] 上先红，两次都让本用例假失败（探针自身腐烂）。
        import hashlib
        import io
        import zipfile

        d = os.path.join(tmp, "ba")
        os.makedirs(d)
        os.makedirs(os.path.join(d, "app", "src", "main", "assets", "builtin"))
        prop = b"id=m\nname=X\nversion=v1\nversionCode=1\n"
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w", zipfile.ZIP_STORED) as zf:
            zf.writestr("module.prop", prop)
            zf.writestr("customize.sh", b"SKIPUNZIP=1\n")
        payload = buf.getvalue()
        with open(os.path.join(d, "app", "src", "main", "assets", "builtin", "x.zip"),
                  "wb") as fh:
            fh.write(payload)
        manifest = os.path.join(d, "app", "builtin-components.json")
        kotlin_dir = os.path.join(d, "app", "src", "main", "java", "com", "sproot",
                                  "manager", "core")
        os.makedirs(kotlin_dir, exist_ok=True)

        def _write_builtin_fixture(sha):
            kotlin_src = (
                "package com.sproot.manager.core\n"
                "object BuiltinComponents {\n"
                "    val COMPONENTS: List<Component> = listOf(\n"
                "        Component(\n"
                '            id = "x",\n'
                '            name = "X",\n'
                '            version = "v1",\n'
                "            versionCode = 1,\n"
                '            moduleId = "m",\n'
                '            assetName = "x.zip",\n'
                "            size = %dL,\n" % len(payload) +
                '            sha256 = "' + sha + '",\n'
                '            license = "MIT",\n'
                '            licenseUrl = "u2",\n'
                '            sourceUrl = "u",\n'
                '            notes = "n",\n'
                "            injectMountDevice = false,\n"
                "        ),\n"
                "    )\n"
                "}\n")
            with open(os.path.join(kotlin_dir, "BuiltinComponents.kt"), "w",
                      encoding="utf-8") as fh:
                fh.write(kotlin_src)
            with open(manifest, "w", encoding="utf-8") as fh:
                fh.write(
                    '{"schema":1,"components":[{"id":"x","name":"X","version":"v1",'
                    '"version_code":1,"module_id":"m",'
                    '"file":"app/src/main/assets/builtin/x.zip","size":%d,'
                    % len(payload) +
                    '"sha256":"' + sha + '",'
                    '"license":"MIT","license_url":"u2","source_url":"u",'
                    '"notes":"n","inject_mount_device":false}]}\n')

        _write_builtin_fixture("0" * 64)
        results.append(case("builtin_assets 负样本：sha256 漂移", "check_builtin_assets.py",
                            ["--root", d], True, must_contain="sha256 漂移"))

        # 反向：把清单与 Kotlin 都改成真实 sha256 就必须放行（证明它不是无脑拒）
        _write_builtin_fixture(hashlib.sha256(payload).hexdigest())
        results.append(case("builtin_assets 正样本：sha256 与清单一致",
                            "check_builtin_assets.py", ["--root", d], False))
    finally:
        shutil.rmtree(tmp, ignore_errors=True)

    print("")
    bad = results.count(False)
    print("汇总：%d 个用例，%d 个不符合预期" % (len(results), bad))
    if bad:
        print("判定：FAIL —— 有门禁在负样本上没有变红（等价于永远 PASS）")
        return 1
    print("判定：PASS —— 5 个无自检门禁均在坏样本上变红、在好样本上放行")
    return 0


if __name__ == "__main__":
    sys.exit(main())
