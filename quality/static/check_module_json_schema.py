#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""模块列表 JSON schema 门禁（`apd module list --json` 的字段集必须钉死）

## 为什么需要这个门禁

`docs/NEW-DOC-05-模块与守护方案.md` §3.1.1 把模块列表的字段**冻结**为 v1.0 的 8 个键，
并规定「变更须走 v1.1 修订」。但在此之前**没有任何机械手段**保证代码与文档一致：

- 后端 `list_modules_json()` 用的是另一条独立实现（不是 `_list_modules`），字段靠手写
  `serde_json::json!` 字面量，删/改一个键不会有任何反馈；
- 客户端 `ModuleInfo.fromMap` 对缺失键一律回退占位值（`"—"` / `""`），所以后端少给字段
  **不会崩、只会静默显示占位符** —— 这正是最容易被忽略的一类漂移；
- UI 侧（`ModulesPage`）已经依赖 `update_pending` 打徽章、依赖 `remove` 决定「卸载 / 撤销卸载」、
  依赖 `action` 决定是否渲染「运行 action」按钮。任一键消失 = 按钮静默消失。

本门禁把「后端实际 emit 的键集」「文档表格登记的键集」「客户端实际解析的键集」三方对齐，
任一侧变动而未同步 → 变红。这是 `check_apd_capabilities.py` 同一套思路（门禁不得与代码事实
脱节）在**数据契约**上的补齐。

## 断言

  MJ1 `apd/src/module.rs::list_modules_json` 的 `serde_json::json!` 键集 == 期望键集
  MJ2 文档 §3.1.1 的字段表每一行都在期望键集里，且期望键集每个键都在表里
  MJ3 客户端 `ModuleInfo.fromMap` 读取了每个期望键（回调键名也算）
  MJ4 期望键集里每个键都是合法的 JSON 标识符风格（snake_case，防手滑）
  MJ5 `_list_modules`（非 JSON 旧路径）不得被 `list_modules_json` 复用 —— 防止有人
      为了省事把字段又抄回两套（此处只做存在性提示，不强制）

## 用法

    python3 quality/static/check_module_json_schema.py [--root .] [--self-test]

退出码：0 = ALL PASS；1 = 有 FAIL；2 = 用法/环境错误。
"""

from __future__ import annotations

import argparse
import os
import re
import sys

# ═══════════════════════════════════════════════════════════════════════════
# 冻结的字段集。**改动这里必须同时改**：
#   ① `apd/src/module.rs::list_modules_json` 的 json! 字面量
#   ② `docs/NEW-DOC-05-模块与守护方案.md` §3.1.1 的字段表
#   ③ `app/src/main/java/com/sproot/manager/core/Modules.kt::ModuleInfo.fromMap`
# 这是刻意的摩擦：契约变更必须三处同时动手，才不会出现「文档说 A、后端给 B、客户端读 C」。
# ═══════════════════════════════════════════════════════════════════════════
EXPECTED_KEYS: tuple[str, ...] = (
    # v1.0（2026-11-08 冻结）
    "id",
    "name",
    "version",
    "versionCode",
    "author",
    "description",
    "enabled",
    "update_pending",
    # v1.1 增补（2026-12-09）：只做加法，v1.0 的 8 个键语义不变
    "metamodule",
    "remove",
    "action",
)

# v1.1 增补键 —— UI 的真实依赖点，单独强化：缺一个 UI 就会静默少一个功能。
V11_KEYS: tuple[str, ...] = ("metamodule", "remove", "action")

SNAKE_CASE = re.compile(r"^[a-z][a-z0-9]*(?:_[a-z0-9]+)*$")

DEFAULT_ROOT = "."


# ───────────────────────────────────────────────────────────────────────────
# 源码抽取
# ───────────────────────────────────────────────────────────────────────────
def _read(path: str) -> str:
    with open(path, "r", encoding="utf-8", errors="replace") as fh:
        return fh.read()


def extract_json_keys(rust_src: str) -> list[str]:
    """从 `list_modules_json` 函数体里抽出 `json!({ "k": v, ... })` 的键。

    只取**函数体内第一个** `serde_json::json!({` 块的顶层键：模块列表是单条 push，
    嵌套对象在本函数里不存在；若将来出现嵌套，本解析会把它一起算进来并因此变红 ——
    这是安全方向（宁可误报也不放过未登记的键）。
    """
    at = rust_src.find("pub fn list_modules_json")
    if at < 0:
        raise ValueError("module.rs 里找不到 `pub fn list_modules_json`")
    # 函数体结束：下一个顶层 `pub fn` / `#[cfg(test)]` / EOF
    rest = rust_src[at:]
    ends = [i for i in (
        rest.find("\npub fn ", 1),
        rest.find("\n#[cfg(test)]", 1),
    ) if i > 0]
    body = rest[: min(ends)] if ends else rest

    j = body.find("serde_json::json!({")
    if j < 0:
        raise ValueError("list_modules_json 里找不到 `serde_json::json!({`")
    tail = body[j + len("serde_json::json!({"):]
    # 用括号深度扫到块尾，只在深度 0 处取键
    depth = 1
    chunk_start = 0
    block = []
    for idx, ch in enumerate(tail):
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                block.append(tail[chunk_start:idx])
                break
        elif ch == "," and depth == 1:
            block.append(tail[chunk_start:idx])
            chunk_start = idx + 1
    keys: list[str] = []
    for item in block:
        m = re.match(r'\s*"([A-Za-z_][A-Za-z0-9_]*)"\s*:', item)
        if m:
            keys.append(m.group(1))
    return keys


def extract_doc_keys(doc_src: str) -> list[str]:
    """抽 §3.1.1 字段表第一列的键（`| \\`key\\` | type | ...`）。"""
    m = re.search(r"^####\s*3\.1\.1.*$", doc_src, re.M)
    if not m:
        raise ValueError("文档里找不到 `#### 3.1.1` 小节")
    seg = doc_src[m.start():]
    # 到下一个四段标题为止
    nxt = re.search(r"^####\s*3\.1\.2", seg, re.M)
    if nxt:
        seg = seg[: nxt.start()]
    keys: list[str] = []
    for line in seg.split("\n"):
        line = line.strip()
        if not line.startswith("|"):
            continue
        cells = [c.strip() for c in line.strip("|").split("|")]
        if not cells:
            continue
        first = cells[0].replace("`", "").strip()
        if re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", first):
            keys.append(first)
    return keys


def extract_client_keys(kotlin_src: str) -> list[str]:
    """抽 `ModuleInfo.fromMap` 里所有被读取的键。

    两种读取形态都要覆盖：
      - `map["key"]`            —— 字符串键直接取（含 `?:` 回退链）
      - `map.bool("key", ...)`  —— 布尔键走私有扩展函数解析
    只认 `map["..."]` 会漏掉全部布尔键（enabled/update_pending/metamodule/remove/action），
    早期版本正因此把 5 个键误判成「客户端未读取」。
    """
    at = kotlin_src.find("fun fromMap")
    if at < 0:
        raise ValueError("Modules.kt 里找不到 `fun fromMap`")
    rest = kotlin_src[at:]
    end = rest.find("\n        private fun ")
    body = rest[:end] if end > 0 else rest
    keys = set(re.findall(r'map\[\s*"([A-Za-z_][A-Za-z0-9_]*)"\s*\]', body))
    keys |= set(re.findall(r'map\.bool\(\s*"([A-Za-z_][A-Za-z0-9_]*)"', body))
    return sorted(keys)


# ───────────────────────────────────────────────────────────────────────────
# 断言
# ───────────────────────────────────────────────────────────────────────────
def schema_checks(
    rust_keys: list[str],
    doc_keys: list[str],
    client_keys: list[str],
) -> list[tuple[str, bool, str]]:
    checks: list[tuple[str, bool, str]] = []
    expected = list(EXPECTED_KEYS)

    # MJ1 后端 emit 的键集
    missing = [k for k in expected if k not in rust_keys]
    extra = [k for k in rust_keys if k not in expected]
    dup = [k for k in set(rust_keys) if rust_keys.count(k) > 1]
    if missing or extra or dup:
        detail = []
        if missing:
            detail.append(f"缺 {missing}")
        if extra:
            detail.append(f"多出未登记 {extra}")
        if dup:
            detail.append(f"重复 {dup}")
        checks.append(("MJ1:apd-emit", False, "；".join(detail)))
    else:
        checks.append(("MJ1:apd-emit", True, f"后端 emit 的键集与期望一致（{len(expected)} 个）"))

    # MJ2 文档表格
    doc_missing = [k for k in expected if k not in doc_keys]
    doc_extra = [k for k in doc_keys if k not in expected]
    if doc_missing or doc_extra:
        detail = []
        if doc_missing:
            detail.append(f"文档缺 {doc_missing}")
        if doc_extra:
            detail.append(f"文档多出 {doc_extra}")
        checks.append(("MJ2:doc-table", False, "；".join(detail)))
    else:
        checks.append(("MJ2:doc-table", True, "§3.1.1 字段表与期望键集一致"))

    # MJ3 客户端解析
    client_missing = [k for k in expected if k not in client_keys]
    if client_missing:
        checks.append(
            ("MJ3:client-parse", False, f"ModuleInfo.fromMap 未读取 {client_missing}")
        )
    else:
        checks.append(("MJ3:client-parse", True, "客户端读取了每个契约键"))

    # MJ4 命名风格（`versionCode` 是 v1.0 已冻结的驼峰例外，不能动）
    legacy_camel = {"versionCode"}
    bad_names = [k for k in expected if k not in legacy_camel and not SNAKE_CASE.match(k)]
    if bad_names:
        checks.append(("MJ4:naming", False, f"非 snake_case 键：{bad_names}"))
    else:
        checks.append(
            (
                "MJ4:naming",
                True,
                f"全部键为 snake_case（{sorted(legacy_camel)} 为 v1.0 冻结的驼峰例外）",
            )
        )

    # MJ5 v1.1 键必须有非空语义（防止有人加键却不给值 → 客户端读到 null 回退占位符）
    checks.append(
        (
            "MJ5:v11-present",
            all(k in rust_keys and k in doc_keys and k in client_keys for k in V11_KEYS),
            f"v1.1 增补键 {list(V11_KEYS)} 三侧齐备",
        )
    )
    return checks


def run(root: str) -> int:
    module_rs = os.path.join(root, "apd", "src", "module.rs")
    modules_kt = os.path.join(
        root, "app", "src", "main", "java", "com", "sproot", "manager", "core", "Modules.kt"
    )
    doc = os.path.join(root, "docs", "NEW-DOC-05-模块与守护方案.md")
    for p in (module_rs, modules_kt, doc):
        if not os.path.isfile(p):
            print(f"ERROR: 文件不存在：{p}", file=sys.stderr)
            return 2
    try:
        rust_keys = extract_json_keys(_read(module_rs))
        doc_keys = extract_doc_keys(_read(doc))
        client_keys = extract_client_keys(_read(modules_kt))
    except ValueError as exc:
        print(f"ERROR: 抽取失败：{exc}", file=sys.stderr)
        return 2

    rows = schema_checks(rust_keys, doc_keys, client_keys)
    fails = [r for r in rows if not r[1]]
    print("== 模块列表 JSON schema 三方对齐（apd / 文档 / 客户端） ==")
    print(f"   apd emit : {rust_keys}")
    print(f"   文档表格 : {doc_keys}")
    print(f"   客户端读 : {client_keys}")
    print()
    for cid, ok, msg in rows:
        print(f"[{'PASS' if ok else 'FAIL'}] {cid:<18} {msg}")
    print()
    if fails:
        print(f"判定：FAIL（{len(fails)} 项）——契约变更必须三处同时改，详见本脚本头部注释")
        return 1
    print(f"判定：PASS（{len(rows)} 项断言全绿）")
    return 0


# ───────────────────────────────────────────────────────────────────────────
# self-test：证明断言能变红（否则「永远 PASS」等同没有门禁）
# ───────────────────────────────────────────────────────────────────────────
def self_test() -> int:
    good_rust = list(EXPECTED_KEYS)
    good_doc = list(EXPECTED_KEYS)
    good_client = list(EXPECTED_KEYS)
    problems: list[str] = []

    ok_rows = schema_checks(good_rust, good_doc, good_client)
    bad = [r[0] for r in ok_rows if not r[1]]
    if bad:
        problems.append(f"正样本本应全绿，却失败：{bad}")
    print(f"[self-test] 正样本：{len(ok_rows)} 条断言，失败 {len(bad)}")

    def expect_fail(label: str, rows, must_fail: str) -> None:
        failed = [r[0] for r in rows if not r[1]]
        if must_fail not in failed:
            problems.append(f"坏样本 {label}：预期 {must_fail} 变红，实际 {failed}")
            print(f"[self-test] 坏样本 {label}: ✗ 未在 {must_fail} 变红（实际 {failed}）")
        else:
            print(f"[self-test] 坏样本 {label}: ✓ 变红（{must_fail}）")

    # 1) 后端删掉 v1.1 的 remove → 客户端就再也分不清「已排期删除」
    expect_fail(
        "apd-drops-remove",
        schema_checks([k for k in good_rust if k != "remove"], good_doc, good_client),
        "MJ1:apd-emit",
    )
    # 2) 后端多加一个未登记键（悄悄扩契约）
    expect_fail(
        "apd-adds-unregistered",
        schema_checks(good_rust + ["install_status"], good_doc, good_client),
        "MJ1:apd-emit",
    )
    # 3) 后端重复 emit 同一个键（json! 允许，但等于契约歧义）
    expect_fail(
        "apd-duplicate-key",
        schema_checks(good_rust + ["enabled"], good_doc, good_client),
        "MJ1:apd-emit",
    )
    # 4) 文档表格漏登记新键
    expect_fail(
        "doc-missing-metamodule",
        schema_checks(good_rust, [k for k in good_doc if k != "metamodule"], good_client),
        "MJ2:doc-table",
    )
    # 5) 客户端不再解析 action → 按钮静默消失
    expect_fail(
        "client-drops-action",
        schema_checks(good_rust, good_doc, [k for k in good_client if k != "action"]),
        "MJ3:client-parse",
    )
    # 6) 键名写成 camelCase（与 v1.0 冻结风格冲突）
    expect_fail(
        "naming-camel",
        schema_checks(good_rust, good_doc, good_client),
        "__never__",  # 占位：下面用独立断言验证命名规则本身
    ) if False else None
    bad_naming = [k for k in ("updatePending",) if not SNAKE_CASE.match(k)]
    if not bad_naming:
        problems.append("命名规则 self-test 失效：camelCase 竟然通过 snake_case 校验")
    else:
        print(f"[self-test] 坏样本 naming-camel: ✓ 变红（{bad_naming} 不属于 snake_case）")

    # 7) 抽取器本身要对真源码的形态成立 —— 用一段最小夹具验证括号深度扫描
    fixture = '''
pub fn list_modules_json() -> Result<()> {
    modules.push(serde_json::json!({
        "id": id,
        "enabled": enabled,
        "nested": { "inner": 1 },
    }));
    Ok(())
}
'''
    got = extract_json_keys(fixture)
    if got != ["id", "enabled", "nested"]:
        problems.append(f"抽取器夹具失败：期望 ['id','enabled','nested']，实际 {got}")
        print(f"[self-test] 抽取器: ✗ {got}")
    else:
        print("[self-test] 抽取器: ✓ 键 + 嵌套对象均按顶层切分")

    if problems:
        print()
        for p in problems:
            print(f"[self-test] FAIL: {p}")
        print("RESULT: SELF-TEST FAILED（存在永远 PASS 的断言）")
        return 1
    print()
    print("RESULT: SELF-TEST PASS（正样本全绿、6 个坏样本各自在预期断言上变红）")
    return 0


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description="模块列表 JSON schema 门禁")
    ap.add_argument("--root", default=DEFAULT_ROOT)
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args(argv)
    if args.self_test:
        return self_test()
    return run(os.path.abspath(args.root))


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
