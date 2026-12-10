#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""内置模块物料校验（推前自检 #4）：清单 ↔ 磁盘 ↔ Kotlin 表 三方一致。

背景：内置 NeoZygisk / Mountify 的官方 release zip 直接打进 APK，清单
`app/builtin-components.json` 记录 size + sha256 + 来源 + 许可证，保证**可复现**且
"没有被悄悄替换"。但清单只是一份仓库里的 JSON —— 真正随包、真正被设置页用的是
Kotlin 里硬编码的那张表（`core/BuiltinComponents.kt` 的 `COMPONENTS`，因为它读不到
assets 之外的清单，见该文件 KDoc）。两边一旦漂移，用户看到的来源/哈希就是**假的**，
而编译器与所有其它门禁都不会抱怨 —— 这正是本项目最怕的「静默失效」。

本脚本校验五件事：
  1. 清单 JSON 合法、每个组件字段齐全（见 REQUIRED_FIELDS）；
  2. 磁盘文件存在、size 一致、sha256 一致（漂移 → 失败）；
  3. assets 目录里没有"未登记"的 zip（防止漏登记/私货）；
  4. **Kotlin `BuiltinComponents.COMPONENTS` 与清单逐字段一致**，且两边组件集合相同
     （多一个少一个都算错）。`notes` 会按 Kotlin 规则拼接 `+` 并解转义后比对整串。
  5. **清单对 zip 内部的描述必须与 zip 实际内容相符**：`module.prop` 的 `id` /
     `versionCode`、`customize.sh` 是否存在、以及 `inject_mount_device` 与
     `config.sh` 里 `MOUNT_DEVICE_NAME` 的对应关系。

为什么第 5 条不可省：前四条都拿 sha256 当锚，而 sha256 只证明"zip 没变"，**不证明
清单对它的描述是对的**。把 `module_id` 手写成错的值，zip 一个字节没动 → sha256 仍然
匹配 → 前四条全绿，而设置页会把"模块 id=错的值"显示给用户。反过来，`inject_mount_device`
漏标成 false 更危险：装完不注入，overlay 挂载点的 device 名还是 `"overlay"`，
Zygisk 侧按设备名卸载时找不到它 —— 用户看到的是"模块装了但没生效"，没有任何报错。

为什么不做通用 Kotlin 解析：只认 `Component(...)` 这一种形状。结构一旦变化，本脚本
**解析失败并报红**，而不是静默放过 —— 报红好过假绿。

用法：python3 quality/static/check_builtin_assets.py [--root .] [--self-test]
退出码：0 通过；1 发现问题。
"""
import argparse
import contextlib
import hashlib
import io
import json
import os
import re
import sys
import zipfile

DEFAULT_ROOT = "."

# 清单侧每个组件必须具备的字段。刻意包含 version_code / module_id / notes /
# inject_mount_device：这几项不参与"磁盘校验"，但参与"Kotlin 表校验"，
# 少登记就无从比对，所以在这里一并要求。
REQUIRED_FIELDS = (
    "id", "name", "version", "version_code", "module_id", "file", "size", "sha256",
    "source_url", "license", "license_url", "notes", "inject_mount_device",
)

ASSET_DIR = "app/src/main/assets/builtin"
MANIFEST_REL = os.path.join("app", "builtin-components.json")
KOTLIN_REL = os.path.join(
    "app", "src", "main", "java", "com", "sproot", "manager", "core", "BuiltinComponents.kt")

# 清单字段 → Kotlin 属性名。`file` 单独比（比的是 basename 与 assetName）。
KOTLIN_FIELDS = (
    ("name", "name"),
    ("version", "version"),
    ("version_code", "versionCode"),
    ("module_id", "moduleId"),
    ("size", "size"),
    ("sha256", "sha256"),
    ("license", "license"),
    ("license_url", "licenseUrl"),
    ("source_url", "sourceUrl"),
    ("notes", "notes"),
    ("inject_mount_device", "injectMountDevice"),
)


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


# ── zip 内部校验（第 5 条：清单对 zip 的描述必须与 zip 实际内容相符） ────────────

# Mountify 的 config.sh 里这一行决定 overlay 挂载点的 device 名；App 装完会把它改成
# "APatch"，好让 NeoZygisk 按设备名找到并 umount。清单的 inject_mount_device=true
# 就是在承诺"这个包里有这一行、且值得改"。
MOUNT_DEVICE_LINE_RE = re.compile(r'^\s*MOUNT_DEVICE_NAME\s*=\s*(.*)$', re.MULTILINE)


def _read_module_prop(zf):
    """从 zip 里读 module.prop，返回 dict（解析不了返回 None）。

    用 java-properties 的宽松子集：`key=value`，跳过空行与 `#` 注释。
    不做转义处理 —— 我们只关心 id / versionCode 这类纯字面量。
    """
    try:
        raw = zf.read("module.prop")
    except KeyError:
        return None
    text = raw.decode("utf-8", errors="replace").lstrip("\ufeff")
    props = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        if "=" not in line:
            continue
        key, _, value = line.partition("=")
        props[key.strip()] = value.strip()
    return props


def _check_zip_contents(root, comp):
    """校验清单对 zip 内部的描述；返回 problem 列表（空表示通过）。"""
    problems = []
    cid = comp["id"]
    rel = comp["file"]
    path = os.path.join(root, rel)
    try:
        with zipfile.ZipFile(path) as zf:
            props = _read_module_prop(zf)
            if props is None:
                problems.append(
                    "[zip:module.prop] 组件 %s 的 zip 里没有 module.prop"
                    "（apd module install 会以 EXIT_MANIFEST_INVALID 拒绝）" % cid)
                return problems
            got_id = props.get("id", "")
            if got_id != comp["module_id"]:
                problems.append(
                    "[zip:module_id] 组件 %s：清单 module_id=%r，但 zip 内 module.prop "
                    "id=%r（设置页/日志会显示错的值）" % (cid, comp["module_id"], got_id))
            got_vc = props.get("versionCode", "")
            want_vc = str(comp["version_code"])
            if got_vc != want_vc:
                problems.append(
                    "[zip:version_code] 组件 %s：清单 version_code=%s，但 zip 内 "
                    "module.prop versionCode=%r" % (cid, want_vc, got_vc))

            names = set(zf.namelist())
            if "customize.sh" not in names:
                problems.append(
                    "[zip:customize.sh] 组件 %s 的 zip 根目录没有 customize.sh"
                    "（apd 的 installer.sh 靠它做安装定制）" % cid)

            # inject_mount_device 的双向对应：标了 true 就必须真有那一行（否则 App
            # 会去 sed 一个不存在的文件）；没标就必须真的没有（否则装完漏注入）。
            has_line = False
            if "config.sh" in names:
                cfg = zf.read("config.sh").decode("utf-8", errors="replace")
                has_line = bool(MOUNT_DEVICE_LINE_RE.search(cfg))
            wants = bool(comp["inject_mount_device"])
            if wants and not has_line:
                problems.append(
                    "[zip:inject_mount_device] 组件 %s 标了 injectMountDevice=true，但 "
                    "zip 内 config.sh 里没有 MOUNT_DEVICE_NAME= 那一行 —— 装完后 App 会"
                    "去 sed 一个不存在的行，改不动又把 verified=false 报给用户" % cid)
            if not wants and has_line:
                problems.append(
                    "[zip:inject_mount_device] 组件 %s 标了 injectMountDevice=false，但 "
                    "zip 内 config.sh 里**有** MOUNT_DEVICE_NAME= —— 装完不会注入，"
                    "overlay 挂载点设备名仍是原值，Zygisk 侧按名卸载会找不到它" % cid)
    except zipfile.BadZipFile as exc:
        problems.append("[zip:corrupt] 组件 %s 的 zip 无法打开：%s" % (cid, exc))
    return problems


# ── Kotlin 表解析（够用即可，结构不符就报错而不是放过） ──────────────────────

def _strip_comments(src):
    """去掉 `//` 与 `/* */` 注释，但保留字符串字面量（含其中的 `//`）。"""
    out = []
    i, n = 0, len(src)
    in_str = False
    while i < n:
        ch = src[i]
        if in_str:
            out.append(ch)
            if ch == "\\" and i + 1 < n:
                out.append(src[i + 1])
                i += 2
                continue
            if ch == '"':
                in_str = False
            i += 1
            continue
        if ch == '"':
            in_str = True
            out.append(ch)
            i += 1
            continue
        if ch == "/" and i + 1 < n and src[i + 1] == "/":
            while i < n and src[i] != "\n":
                i += 1
            continue
        if ch == "/" and i + 1 < n and src[i + 1] == "*":
            i += 2
            while i + 1 < n and not (src[i] == "*" and src[i + 1] == "/"):
                i += 1
            i += 2
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def _matching_paren(src, open_idx):
    """`open_idx` 指向 `(`，返回配套 `)` 的下标（字符串内的括号不计数）。"""
    depth = 0
    i = open_idx
    in_str = False
    while i < len(src):
        ch = src[i]
        if in_str:
            if ch == "\\":
                i += 2
                continue
            if ch == '"':
                in_str = False
            i += 1
            continue
        if ch == '"':
            in_str = True
            i += 1
            continue
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return i
        i += 1
    raise ValueError("括号未配平")


def _split_top_level(body, sep):
    """按顶层分隔符切分（跳过字符串与括号内部）。保留片段原文，便于后续解转义。"""
    parts, cur = [], []
    depth = 0
    in_str = False
    i = 0
    while i < len(body):
        ch = body[i]
        if in_str:
            cur.append(ch)
            if ch == "\\" and i + 1 < len(body):
                cur.append(body[i + 1])
                i += 2
                continue
            if ch == '"':
                in_str = False
            i += 1
            continue
        if ch == '"':
            in_str = True
            cur.append(ch)
            i += 1
            continue
        if ch in "([{":
            depth += 1
            cur.append(ch)
            i += 1
            continue
        if ch in ")]}":
            depth -= 1
            cur.append(ch)
            i += 1
            continue
        if ch == sep and depth == 0:
            parts.append("".join(cur))
            cur = []
            i += 1
            continue
        cur.append(ch)
        i += 1
    tail = "".join(cur)
    if tail.strip():
        parts.append(tail)
    return parts


_ESCAPES = {
    "n": "\n", "t": "\t", "r": "\r", "b": "\b", "f": "\f",
    '"': '"', "\\": "\\", "$": "$", "'": "'",
}


def _unquote(piece):
    """Kotlin 字符串字面量 → 内容；不是字面量返回 None。"""
    piece = piece.strip()
    if len(piece) < 2 or not piece.startswith('"') or not piece.endswith('"'):
        return None
    body = piece[1:-1]
    out = []
    i = 0
    while i < len(body):
        ch = body[i]
        if ch != "\\":
            out.append(ch)
            i += 1
            continue
        nxt = body[i + 1] if i + 1 < len(body) else ""
        if nxt == "u" and i + 6 <= len(body):
            try:
                out.append(chr(int(body[i + 2:i + 6], 16)))
            except ValueError:
                out.append(body[i:i + 6])
            i += 6
            continue
        out.append(_ESCAPES.get(nxt, nxt))
        i += 2
    return "".join(out)


def _eval_value(raw):
    """`key = <value>` 的右侧 → 字符串。

    支持「字符串字面量用 + 连起来」（真实文件里 Mountify 的 notes 就是这么写的），
    也支持数字（含 `L` 后缀）。其它形状原样返回，交给比对去判不同。
    """
    pieces = _split_top_level(raw, "+")
    lits = [_unquote(p) for p in pieces]
    if lits and all(lit is not None for lit in lits):
        return "".join(lits)
    tok = raw.strip()
    if tok.endswith("L") and tok[:-1].isdigit():
        tok = tok[:-1]
    return tok


def _parse_kotlin_components(src):
    """从 BuiltinComponents.kt 抠出 {id: {字段: 值}}，并把 data class 默认值填进缺项。

    填默认值不是"放水"：省略具名参数在 Kotlin 里就等价于取默认值，填进来之后
    语义仍然是"这个组件的 injectMountDevice 实际是什么"，比对强度不变。
    """
    defaults = _parse_kotlin_defaults(src)
    src = _strip_comments(src)
    m = re.search(r"val\s+COMPONENTS\s*:", src)
    if not m:
        raise ValueError("找不到 `val COMPONENTS` 声明")
    lp = src.find("listOf(", m.end())
    if lp < 0:
        raise ValueError("`val COMPONENTS` 之后找不到 `listOf(`")
    open_idx = lp + len("listOf")
    close_idx = _matching_paren(src, open_idx)
    body = src[open_idx + 1:close_idx]

    comps = {}
    pos = 0
    while True:
        m = re.search(r"\bComponent\s*\(", body[pos:])
        if not m:
            break
        start = pos + m.end() - 1          # `(` 的下标
        end = _matching_paren(body, start)
        inner = body[start + 1:end]

        fields = {}
        for piece in _split_top_level(inner, ","):
            if "=" not in piece:
                continue
            key, val = piece.split("=", 1)
            fields[key.strip()] = _eval_value(val)
        for key, val in defaults.items():
            fields.setdefault(key, val)
        if "id" not in fields:
            raise ValueError("有一个 `Component(` 没有 `id` 字段")
        comps[fields["id"]] = fields
        pos = end + 1

    if not comps:
        raise ValueError("COMPONENTS 里没有任何 `Component(...)` 项")
    return comps


def _parse_kotlin_defaults(src):
    """从 `data class Component(...)` 抠出「构造参数 → 声明默认值」。

    为什么必须这么做：`injectMountDevice` 在 data class 上带 `= false` 默认值，
    所以 NeoZygisk 那条**故意省略**这个具名参数（省略 = 取默认），完全合法。
    若把"省略"当成"空字符串"去比对，门禁会对正确代码报红 —— 属于假红。
    """
    src = _strip_comments(src)
    m = re.search(r"data\s+class\s+Component\s*\(", src)
    if not m:
        return {}
    start = m.end() - 1
    end = _matching_paren(src, start)
    inner = src[start + 1:end]
    defaults = {}
    for piece in _split_top_level(inner, ","):
        piece = piece.strip()
        if "val " not in piece and "var " not in piece:
            continue
        mval = re.search(r"(?:val|var)\s+(\w+)\s*:[^=]+=\s*(.+)$", piece, re.S)
        if not mval:
            continue
        defaults[mval.group(1)] = _eval_value(mval.group(2))
    return defaults


def _norm(value):
    if isinstance(value, bool):
        return "true" if value else "false"
    return str(value).strip()


# ── 主校验 ────────────────────────────────────────────────────────────────

def run(root):
    root = os.path.abspath(root)
    manifest = os.path.join(root, MANIFEST_REL)
    if not os.path.isfile(manifest):
        print("::error::缺少清单 %s" % MANIFEST_REL)
        return 1
    try:
        with open(manifest, encoding="utf-8") as fh:
            data = json.load(fh)
    except json.JSONDecodeError as exc:
        print("::error::清单 JSON 解析失败：%s" % exc)
        return 1
    components = data.get("components") or []
    if not components:
        print("::error::清单 components 为空")
        return 1

    bad = 0

    # ── 1+2. 字段齐全、磁盘 size/sha256 一致 ─────────────────────────────
    # 登记集合按"清单里写了什么"算，**不依赖字段是否齐全**：否则一个组件缺字段会
    # 连坐出 [unlisted-asset]（它的 zip 明明登记了）与 [kotlin:unlisted]（它明明在
    # 清单里）两条假报，把真正的错误埋掉。
    registered_files = set()
    listed_ids = set()
    complete = []          # 字段齐全、可参与 Kotlin 比对的组件
    for comp in components:
        if comp.get("id"):
            listed_ids.add(comp["id"])
        if comp.get("file"):
            registered_files.add(os.path.normpath(comp["file"]))
        missing = [f for f in REQUIRED_FIELDS if f not in comp]
        if missing:
            bad += 1
            print("::error::[field] 组件 %r 缺字段：%s" % (comp.get("id"), missing))
            continue
        complete.append(comp)
        rel = comp["file"]
        path = os.path.join(root, rel)
        if not os.path.isfile(path):
            bad += 1
            print("::error::[file] 组件 %s 文件不存在：%s" % (comp["id"], rel))
            continue
        comp_bad = 0
        actual_size = os.path.getsize(path)
        if actual_size != comp["size"]:
            comp_bad += 1
            print("::error::[size] 组件 %s size 漂移：清单=%d 实际=%d（%s）"
                  % (comp["id"], comp["size"], actual_size, rel))
        actual_sha = sha256_of(path)
        if actual_sha != comp["sha256"].lower():
            comp_bad += 1
            print("::error::[sha256] 组件 %s sha256 漂移：清单=%s 实际=%s"
                  % (comp["id"], comp["sha256"], actual_sha))
        # 第 5 条只在磁盘内容确定后跑：sha256 都不对时，zip 内部的描述性校验
        # 意义不大，先让用户去修哈希。注意这里**不 continue** —— 哈希对了、
        # 描述错了正是本文档开头说的那种"sha256 全绿但对用户是假话"的情况。
        if comp_bad == 0:
            for problem in _check_zip_contents(root, comp):
                comp_bad += 1
                print("::error::%s" % problem)
        bad += comp_bad
        if comp_bad == 0:
            print("[ok] %-10s %-14s %9d B  sha256=%s…  (zip 内 module.prop / "
                  "customize.sh / 注入点 均与清单相符)"
                  % (comp["id"], comp["version"], actual_size, actual_sha[:12]))
        else:
            print("[!!] %-10s %-14s 磁盘内容与清单不符（见上）"
                  % (comp["id"], comp["version"]))

    # ── 3. assets 里没有未登记的 zip ─────────────────────────────────────
    asset_dir = os.path.join(root, ASSET_DIR)
    if os.path.isdir(asset_dir):
        for name in sorted(os.listdir(asset_dir)):
            rel = os.path.normpath(os.path.join(ASSET_DIR, name))
            if name.endswith(".zip") and rel not in registered_files:
                bad += 1
                print("::error::[unlisted-asset] %s 未登记到 %s" % (rel, MANIFEST_REL))
    else:
        bad += 1
        print("::error::[unlisted-asset] assets 目录不存在：%s" % ASSET_DIR)

    # ── 4. Kotlin COMPONENTS 与清单逐字段一致 ───────────────────────────
    kotlin_path = os.path.join(root, KOTLIN_REL)
    kotlin = {}
    if not os.path.isfile(kotlin_path):
        bad += 1
        print("::error::[kotlin:missing-file] 找不到 %s —— 设置页用的就是这张表，"
              "文件不在等于此门禁对 Kotlin 侧完全失效" % KOTLIN_REL)
    else:
        with open(kotlin_path, encoding="utf-8") as fh:
            try:
                kotlin = _parse_kotlin_components(fh.read())
            except (ValueError, IndexError) as exc:
                bad += 1
                print("::error::[kotlin:unparsable] %s：%s" % (KOTLIN_REL, exc))

    if kotlin:
        for comp in complete:
            cid = comp["id"]
            k = kotlin.get(cid)
            if k is None:
                bad += 1
                print("::error::[kotlin:missing] 清单登记了 %s，但 Kotlin COMPONENTS 里没有"
                      "（设置页会少一个组件，用户根本装不到它）" % cid)
                continue
            for mkey, kkey in KOTLIN_FIELDS:
                want = _norm(comp[mkey])
                got = _norm(k.get(kkey, ""))
                if want != got:
                    bad += 1
                    print("::error::[kotlin:%s] 组件 %s：清单=%r Kotlin=%r"
                          % (mkey, cid, want, got))
            base = os.path.basename(str(comp["file"]))
            got_asset = _norm(k.get("assetName", ""))
            if base != got_asset:
                bad += 1
                print("::error::[kotlin:assetName] 组件 %s：清单 file basename=%r Kotlin=%r"
                      % (cid, base, got_asset))
        # 用**清单里出现过的全部 id**（含缺字段的那些），否则缺字段的组件会额外
        # 冒出一条「Kotlin 里多出未登记组件」的假报，指向性反而错。
        for cid in sorted(set(kotlin) - listed_ids):
            bad += 1
            print("::error::[kotlin:unlisted] Kotlin 里有 %s，清单里没有登记"
                  "（它的来源/许可证将无处可查）" % cid)

    print("check_builtin_assets: %d component(s), %d problem(s)" % (len(components), bad))
    return 0 if bad == 0 else 1


# ── 自检：正样本必须绿，每个坏样本必须在**预期的那条**断言上变红 ──────────────
#
# 夹具必须是**真 zip**：本门禁第 5 条要打开 zip 读 module.prop / customize.sh /
# config.sh，用 `b"abc"` 当载荷会直接在 [zip:corrupt] 上变红，让所有用例假失败
# （2026-12-10 实测踩到）。

FIXTURE_CUSTOMIZE = b"# fixture customize.sh\nSKIPUNZIP=1\n"
FIXTURE_CONFIG_WITH_DEVICE = (
    b"mountify_mounts=2\n"
    b'FAKE_MOUNT_NAME="mountify"\n'
    b'MOUNT_DEVICE_NAME="overlay"\n'
    b"# EOF\n"
)
FIXTURE_CONFIG_NO_DEVICE = (
    b"mountify_mounts=2\n"
    b'FAKE_MOUNT_NAME="mountify"\n'
    b"# EOF\n"
)


def _fixture_zip_bytes(module_id, version_code, with_device_line,
                       include_customize=True, include_prop=True):
    """造一个结构合法的模块 zip（module.prop + customize.sh [+ config.sh]）。"""
    prop = (
        "id=%s\n"
        "name=Fixture %s\n"
        "version=v1.0\n"
        "versionCode=%d\n"
        "author=nobody\n"
    ) % (module_id, module_id, version_code)
    members = []
    if include_prop:
        members.append(("module.prop", prop.encode("utf-8")))
    if include_customize:
        members.append(("customize.sh", FIXTURE_CUSTOMIZE))
    if with_device_line is not None:
        members.append(
            ("config.sh",
             FIXTURE_CONFIG_WITH_DEVICE if with_device_line
             else FIXTURE_CONFIG_NO_DEVICE))
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_STORED) as zf:
        for name, data in members:
            zf.writestr(name, data)
    return buf.getvalue()


def _fixture_component(cid, **over):
    """一个字段齐全的夹具组件；`over` 覆盖任意字段（用来注入故障）。

    `over` 里的 `module_id` / `version_code` / `inject_mount_device` 会同时决定
    zip 的内容（除非显式传 `zip_module_id` / `zip_version_code` / `zip_has_device`
    去造出"清单与 zip 不一致"的坏样本）。
    """
    module_id = over.get("module_id", "mod_" + cid)
    version_code = over.get("version_code", 100)
    inject = over.get("inject_mount_device", False)
    # zip 实际内容默认与清单一致；显式传 zip_* 才能造出"清单与 zip 不符"的坏样本。
    zip_mid = over.pop("zip_module_id", module_id)
    zip_vc = over.pop("zip_version_code", version_code)
    zip_has_device = over.pop("zip_has_device", inject)
    payload = _fixture_zip_bytes(
        zip_mid, zip_vc, zip_has_device,
        include_customize=over.pop("zip_include_customize", True),
        include_prop=over.pop("zip_include_prop", True))
    comp = {
        "id": cid,
        "name": "测试组件 " + cid.upper(),
        "version": "v1.0",
        "version_code": version_code,
        "module_id": module_id,
        "asset_name": cid + ".zip",
        "size": len(payload),
        "sha256": hashlib.sha256(payload).hexdigest(),
        "license": "MIT",
        "license_url": "https://example.invalid/mit",
        "source_url": "https://example.invalid/" + cid,
        # notes 故意拆两段并含一个需要转义的双引号：Kotlin 侧会用 `+` 连起来、
        # 写成 `\"`，解析器必须拼回整串再比对（真实文件里 Mountify 就是这样）。
        "notes_a": '注入 NAME="X" ',
        "notes_b": "并回读验证",
        "inject_mount_device": inject,
        "_payload": payload,
    }
    comp.update(over)
    return comp


def _write_fixture(root, comps, kotlin_comps=None, kotlin_extra=None,
                   write_kotlin=True):
    """在 root 下造出 assets zip + 清单 + Kotlin 表，返回 (manifest, kotlin)。"""
    os.makedirs(os.path.join(root, ASSET_DIR), exist_ok=True)
    for comp in comps:
        with open(os.path.join(root, ASSET_DIR, comp["asset_name"]), "wb") as fh:
            fh.write(comp["_payload"])

    payload = {
        "schema": 1,
        "components": [
            {
                "id": c["id"],
                "name": c["name"],
                "version": c["version"],
                "version_code": c["version_code"],
                "module_id": c["module_id"],
                "file": ASSET_DIR + "/" + c["asset_name"],
                "size": c["size"],
                "sha256": c["sha256"],
                "source_url": c["source_url"],
                "license": c["license"],
                "license_url": c["license_url"],
                "notes": c["notes_a"] + c["notes_b"],
                "inject_mount_device": c["inject_mount_device"],
            }
            for c in comps
        ],
    }
    manifest = os.path.join(root, MANIFEST_REL)
    os.makedirs(os.path.dirname(manifest), exist_ok=True)
    with open(manifest, "w", encoding="utf-8") as fh:
        json.dump(payload, fh, ensure_ascii=False, indent=2)

    kotlin = os.path.join(root, KOTLIN_REL)
    if write_kotlin:
        table = list(kotlin_comps if kotlin_comps is not None else comps)
        table += list(kotlin_extra or [])
        os.makedirs(os.path.dirname(kotlin), exist_ok=True)
        with open(kotlin, "w", encoding="utf-8") as fh:
            fh.write(_kotlin_source(table))
    return manifest, kotlin


def _kotlin_source(comps):
    """生成一份排版与真实文件同构的 BuiltinComponents.kt。"""
    lines = [
        "package com.sproot.manager.core",
        "",
        "/** 夹具：结构必须与真实文件同形，否则校验器解析不了就是自检的假绿。 */",
        "object BuiltinComponents {",
        "    val COMPONENTS: List<Component> = listOf(",
    ]
    for c in comps:
        lines += [
            "        Component(",
            '            id = "%s",' % c["id"],
            '            name = "%s",' % c["name"],
            '            version = "%s",' % c["version"],
            "            versionCode = %d," % c["version_code"],
            '            moduleId = "%s",' % c["module_id"],
            '            assetName = "%s",' % c["asset_name"],
            "            size = %dL," % c["size"],
            '            sha256 = "%s",' % c["sha256"],
            '            license = "%s",' % c["license"],
            '            licenseUrl = "%s",' % c["license_url"],
            '            sourceUrl = "%s",' % c["source_url"],
            '            notes = "%s" +' % c["notes_a"].replace('"', '\\"'),
            '                "%s",' % c["notes_b"].replace('"', '\\"'),
            "            injectMountDevice = %s,"
            % ("true" if c["inject_mount_device"] else "false"),
            "        ),",
        ]
    lines += ["    )", "}", ""]
    return "\n".join(lines)


def _run(root):
    old = sys.argv
    sys.argv = ["check_builtin_assets.py", "--root", str(root)]
    buf = io.StringIO()
    try:
        with contextlib.redirect_stdout(buf):
            code = run(root)
    finally:
        sys.argv = old
    return code, buf.getvalue()


def _expect(title, code, out, want_ok, must_contain=None):
    ok = (code == 0) == want_ok
    if ok and code == 2:
        ok = False          # argparse/环境错误不是"如期变红"，见 _probe_gate_strength 教训
    if ok and must_contain:
        ok = must_contain in out
    print("  %-56s exit=%-2d 期望%s  %s" % (
        title, code, "0" if want_ok else "非0", "OK" if ok else "**FAIL**"))
    if not ok:
        print("    输出片段：%s" % out.strip().replace("\n", " | ")[:240])
    return ok


def self_test():
    import shutil
    import tempfile

    results = []
    tmp = tempfile.mkdtemp(prefix="builtin-assets-")
    try:
        base = _fixture_component("x")
        second = _fixture_component("y")

        # 1. 正样本：三方一致 → 必须放行
        d = os.path.join(tmp, "ok")
        _write_fixture(d, [base, second])
        results.append(_expect("正样本：清单/磁盘/Kotlin 三方一致", *_run(d), want_ok=True))

        # 2. Kotlin sha256 与清单不一致
        d = os.path.join(tmp, "sha")
        bad_comp = dict(base, sha256="f" * 64)
        _write_fixture(d, [base], kotlin_comps=[bad_comp])
        results.append(_expect("负样本 Kotlin sha256 漂移", *_run(d), want_ok=False,
                               must_contain="kotlin:sha256"))

        # 3. Kotlin size 不一致（清单是对的，磁盘也是对的 → 只有 Kotlin 错了）
        d = os.path.join(tmp, "size")
        _write_fixture(d, [base], kotlin_comps=[dict(base, size=base["size"] + 1)])
        results.append(_expect("负样本 Kotlin size 不一致", *_run(d), want_ok=False,
                               must_contain="kotlin:size"))

        # 4. 清单有两个、Kotlin 只有一个
        d = os.path.join(tmp, "missing")
        _write_fixture(d, [base, second], kotlin_comps=[base])
        results.append(_expect("负样本 Kotlin 少了组件", *_run(d), want_ok=False,
                               must_contain="kotlin:missing"))

        # 5. Kotlin 里多出清单未登记的组件
        d = os.path.join(tmp, "extra")
        _write_fixture(d, [base], kotlin_extra=[_fixture_component("z")])
        results.append(_expect("负样本 Kotlin 多出未登记组件", *_run(d), want_ok=False,
                               must_contain="kotlin:unlisted"))

        # 6. injectMountDevice 被改（B 步最危险的静默失效：不注入就没人卸载挂载点）
        d = os.path.join(tmp, "inject")
        _write_fixture(d, [base], kotlin_comps=[dict(base, inject_mount_device=True)])
        results.append(_expect("负样本 Kotlin injectMountDevice 被改", *_run(d),
                               want_ok=False, must_contain="kotlin:inject_mount_device"))

        # 7. notes 的第二段被改 → 证明比对的是 `+` 拼接后的整串，不是只看第一段
        d = os.path.join(tmp, "notes")
        _write_fixture(d, [base],
                       kotlin_comps=[dict(base, notes_b="并回读（被改过）")])
        results.append(_expect("负样本 Kotlin notes 拼接后不一致", *_run(d),
                               want_ok=False, must_contain="kotlin:notes"))

        # 8. Kotlin 文件缺失（门禁必须报红，而不是静默跳过 Kotlin 侧）
        d = os.path.join(tmp, "nofile")
        _write_fixture(d, [base], write_kotlin=False)
        results.append(_expect("负样本 Kotlin 文件缺失", *_run(d), want_ok=False,
                               must_contain="kotlin:missing-file"))

        # 9. 磁盘 sha256 漂移（原有断言仍然活着，没被新逻辑挤掉）
        d = os.path.join(tmp, "disk")
        _write_fixture(d, [dict(base, sha256="0" * 64)])
        results.append(_expect("负样本 磁盘 sha256 漂移", *_run(d), want_ok=False,
                               must_contain="sha256 漂移"))

        # 10. 清单缺一个字段 → 必须只报 [field]，且**不得**连坐出
        #     [unlisted-asset] / [kotlin:unlisted]（这两个假报会指向错误的地方，
        #     让人去查 zip 和 Kotlin 表，而真正该改的是清单里少的那一列）
        d = os.path.join(tmp, "field")
        _write_fixture(d, [base])
        mpath = os.path.join(d, MANIFEST_REL)
        with open(mpath, encoding="utf-8") as fh:
            payload = json.load(fh)
        payload["components"][0].pop("inject_mount_device")
        with open(mpath, "w", encoding="utf-8") as fh:
            json.dump(payload, fh, ensure_ascii=False, indent=2)
        code, out = _run(d)
        ok = _expect("负样本 清单缺字段（不得连坐假报）", code, out, want_ok=False,
                     must_contain="[field]")
        if ok and ("[unlisted-asset]" in out or "[kotlin:unlisted]" in out):
            print("    连坐假报出现：缺一个字段不该继续指控 zip 未登记 / Kotlin 多组件")
            ok = False
        results.append(ok)

        # 11. ★ 清单把 module_id 写成错的值，zip 一个字节没动 → sha256 仍然匹配，
        #     前四条全绿。这正是第 5 条要抓的"哈希对了但清单在说假话"。
        #     注意：必须**显式**让 zip 用原 id（zip_module_id），否则 zip 会跟着
        #     清单一起改，两边又一致了 —— 造不出坏样本。
        d = os.path.join(tmp, "zipmid")
        _write_fixture(d, [_fixture_component(
            "x", module_id="wrong_id", zip_module_id="mod_x")])
        results.append(_expect("负样本 清单 module_id 与 zip 内 module.prop 不符",
                               *_run(d), want_ok=False, must_contain="zip:module_id"))

        # 12. version_code 同构（用户会拿它判断"要不要更新"）
        d = os.path.join(tmp, "zipvc")
        _write_fixture(d, [_fixture_component(
            "x", version_code=999, zip_version_code=100)])
        results.append(_expect("负样本 清单 version_code 与 zip 内 module.prop 不符",
                               *_run(d), want_ok=False,
                               must_contain="zip:version_code"))

        # 13. 标了 injectMountDevice=true 但 zip 里没有那一行 → App 会去 sed 空处
        d = os.path.join(tmp, "inject-yes")
        _write_fixture(d, [_fixture_component(
            "x", inject_mount_device=True, zip_has_device=False)])
        results.append(_expect("负样本 标了注入但 zip 里没有 MOUNT_DEVICE_NAME 行",
                               *_run(d), want_ok=False,
                               must_contain="zip:inject_mount_device"))

        # 14. ★ 反向：标了 false 但 zip 里**有**那一行 → 装完不注入，挂载点设备名
        #     仍是 "overlay"，Zygisk 按名卸载找不到 → "装了但没生效"且无任何报错。
        d = os.path.join(tmp, "inject-no")
        _write_fixture(d, [_fixture_component(
            "x", inject_mount_device=False, zip_has_device=True)])
        results.append(_expect("负样本 漏标注入但 zip 里有 MOUNT_DEVICE_NAME 行",
                               *_run(d), want_ok=False,
                               must_contain="zip:inject_mount_device"))

        # 15. zip 里没有 customize.sh（apd 的 installer 靠它，装到一半才发现就晚了）
        d = os.path.join(tmp, "nocustomize")
        _write_fixture(d, [_fixture_component("x", zip_include_customize=False)])
        results.append(_expect("负样本 zip 内缺 customize.sh", *_run(d),
                               want_ok=False, must_contain="zip:customize.sh"))

        # 16. zip 里没有 module.prop（apd 会以 EXIT_MANIFEST_INVALID 拒绝）
        d = os.path.join(tmp, "noprop")
        _write_fixture(d, [_fixture_component("x", zip_include_prop=False)])
        results.append(_expect("负样本 zip 内缺 module.prop", *_run(d),
                               want_ok=False, must_contain="zip:module.prop"))

        # 17. 正样本：真 inject_mount_device=true 且 zip 真有那一行 → 必须放行
        #     （证明第 5 条不是"凡有 config.sh 就报红"的无脑拒绝）
        d = os.path.join(tmp, "inject-ok")
        _write_fixture(d, [_fixture_component("w", inject_mount_device=True)])
        results.append(_expect("正样本 注入标记与 zip 相符", *_run(d), want_ok=True))
    finally:
        shutil.rmtree(tmp, ignore_errors=True)

    print("")
    bad = results.count(False)
    print("汇总：%d 个用例，%d 个不符合预期" % (len(results), bad))
    if bad:
        print("RESULT: SELF-TEST FAIL —— 有样本没有落在预期断言上")
        return 1
    print("RESULT: SELF-TEST PASS（正样本绿、%d 个坏样本各自在预期断言上变红）"
          % (len(results) - 1))
    return 0


def main(argv=None):
    ap = argparse.ArgumentParser(description="内置模块物料校验（清单/磁盘/Kotlin 三方一致）")
    ap.add_argument("--root", default=DEFAULT_ROOT)
    ap.add_argument("--self-test", action="store_true",
                    help="用正/负样本验证本门禁自身是否真的会红")
    args = ap.parse_args(argv)
    if args.self_test:
        return self_test()
    return run(args.root)


if __name__ == "__main__":
    sys.exit(main())
