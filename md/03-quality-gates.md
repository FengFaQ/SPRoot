# 质量门禁体系

> 位置：`quality/static/`（14 个脚本）+ `tools/apd_test_audit.py`
> CI 接线：`.github/workflows/ci-static.yml`、`apd.yml`、`apk.yml`、`licenses.yml`

## 为什么要写这么多 Python 检查器

**本机不编译。** `apps/web` 之外的一切构建（Gradle APK、Cargo 交叉编译）都只走 GitHub Actions。这意味着：

- 提交前对 Kotlin 的「能不能编译」一无所知；
- 一次 CI 往返要几分钟到十几分钟；
- 一个语法错（比如 [01-session](01-session-2026-12-10.md) 第 13 条那个 `Unclosed comment`）要等一趟 CI 才暴露。

于是把「编译器本来会告诉我们的事」提前用 Python 静态做掉。这些检查器不追求完备，追求**在 CI 之前拦掉已知的错误族**。

## 14 个门禁的职责

| 脚本 | 行数 | 守什么 | 自检 |
|---|---|---|---|
| `check_kt_syntax.py` | 307 | Kotlin 词法/括号/块注释深度/字符串闭合 | ✅ 7 例 |
| `check_kt_signatures.py` | 363 | 函数签名与参数类型一致性 | ✗ |
| `check_kt_imports.py` | 298 | 跨包类型可解析、禁用图标族、重复 import | ✗ |
| `check_apk_payload.py` | 730 | APK 产物内容（natives / 提交标记 / 内置组件 zip） | ✅ 12 例 |
| `check_builtin_assets.py` | 893 | 清单 ↔ 磁盘 ↔ Kotlin 表 ↔ zip 内部，四方一致 | ✅ 17 例 |
| `check_apd_capabilities.py` | 491 | apd 二进制能力标记 + CLI 契约源码侧一致 | ✅ 6 例 |
| `check_licenses.py` | 343 | `LICENSES.md` 的 sha256 与上游文件一致（含 LF 归一化） | ✅ 5 例 |
| `check_ci_wiring.py` | 365 | **门禁自己有没有被 CI 调用** | ✗ |
| `check_module_json_schema.py` | 386 | `apd module list --json` 的 schema 与 Kotlin 模型对齐 | ✗ |
| `check_error_codes.py` | 167 | 错误码表在文档 / Kotlin / apd 三处一致 | ✗ |
| `check_rc_template.py` | 385 | `init.sproot.rc` 模板与注入代码一致 | ✗ |
| `check_device_crash_regressions.py` | 882 | 历史闪退形态不再出现 | ✗ |
| `verify_patch.py` | 2270 | 修补链产物验证（AVB / header / ramdisk） | ✗ |
| `_probe_gate_strength.py` | 244 | 给没有自检的门禁喂**坏样本**，证明它们真的会红 | — |

`tools/apd_test_audit.py`（401 行）住在 `tools/` 而非 `quality/static/`，原因见下。

## 铁的规则一：有 `--self-test` 就必须进 CI

`check_ci_wiring.py` 的 `WIRE-3` 规则会扫 `quality/static/*.py`，凡带 `--self-test` 的，必须在某个 workflow 里被调用。

这条规则存在的理由，是它抓到了真实情况：`check_kt_syntax.py` 加了 `--self-test` 之后忘了接线，`check_ci_wiring.py` 立刻报

```
[WIRE-3] FAIL check_kt_syntax.py 有 --self-test 但 CI 未调用它（自检只是本地玩具）
汇总：FAIL=1
```

**没接线的自检等于没有。** 它只在你记得跑的时候跑，而人不会记得。

## 铁的规则二：自检必须先证明「它在修之前是绿的」

这是这一轮最贵的教训，两次踩到：

### 第一次：`check_licenses.py` 的自检自己写错了

夹具的逻辑是「造一个 15 文件的假仓库 + 一张 `LICENSES.md` 表，然后篡改其中一个文件，期望门禁变红」。但它先按**已篡改**的 `body` 算 sha256 写进期望值，**然后**才给文件追加篡改行：

```python
# 错的
body = f"// {rel}\nint patch_{rel.count('_')}(void) {{ return 1; }}\n"
if rel == tamper: body += "// 这一行是篡改：文档记录的指纹不再匹配\n"
target.write_bytes(...)   # 篡改后的内容落盘
blob = body.encode()      # ← 同一个篡改后的 body 当"期望值"
sha = hashlib.sha256(blob).hexdigest()
```

结果：文档期望值 == 实际内容，两个「内容被篡改」的负样本**永远 exit 0**。修法是把期望值计算前移到篡改之前。

### 第二次：`check_kt_syntax.py` 的块注释深度从未置 1

这在 [01-session](01-session-2026-12-10.md) 第 13 条详述。要点：检查器算 depth 0、编译器算 depth 1，**检查器报「干净」而编译器报 `Unclosed comment`**。同一次提交的 `ci-static` 是绿的，`Build SPRoot Manager APK` 是红的。

修法除 `block_depth = 1` 外，加了 7 例自检，**第一条钉的就是这个形态**（`` KDoc 里写 `apd/**` 期望红 ``）。修前 `problems=0`，修后 `problems=1`。

### 由此得出的判据

> 凡自写词法/结构检查器，必须有一个用例**专门喂它最想抓的形态**，并且**先证明该用例在修之前是绿的**（否则你不知道这个用例有没有在测东西）。

## 铁的规则三：白名单类门禁必须双向断言

`tools/apd_test_audit.py` 的 `--gate` 维护一份 `EXPECTED_NON_HOST` 白名单，登记「不能在 Linux host 上跑的测试」。目前只有一条：

```python
EXPECTED_NON_HOST = {
    "apd/src/deploy.rs::avb_probe_works_on_a_real_block_device": "需要真实块设备…"
}
```

它同时断言**两个方向**：

- `unregistered = actual - EXPECTED_NON_HOST` 非空 → 有新测试碰设备却没登记 → **红**
- `stale = EXPECTED_NON_HOST - actual` 非空 → 登记的测试没了或修好了 → **红**

只做前者的白名单会腐化成「永远绿」—— 登记项永不过期，越积越多，最后没人知道哪些是真的。

## 铁的规则四：`exit 2` 不是「变红」

`_probe_gate_strength.py` 给 5 个没有自检的门禁喂坏样本，判定条件是 `code != 0`。但它把 `--repo-root` 传给只认 `--root` 的门禁 → argparse 退 **2** → 显示 OK，而实际**一条断言都没跑**。

现在所有探针/自检里 `code == 2` 一律判该用例失败：

```python
if code == 2:
    print("  %-58s exit=%-3d 期望%s  %s" % (..., 
        "**FAIL（探针传参错误：exit=2 是用法/环境错误，不是门禁断言变红）**"))
    return False
```

## 铁的规则五：子进程编码要显式指定

`_probe_gate_strength.py` 的另一处假绿：门禁文案是中文，Windows 下 Python 默认按 cp936(GBK) 写 stdout，父进程 `encoding="utf-8"` 解码 → `must_contain="sha256 漂移"` 永远不命中 → 被误判成「门禁没红」。

修法是给子进程强加环境：

```python
env = dict(os.environ)
env["PYTHONIOENCODING"] = "utf-8"
env["PYTHONUTF8"] = "1"
p = subprocess.run([sys.executable, "-X", "utf8", ...], encoding="utf-8", env=env)
```

本机执行所有 Python 命令时也一律 `python -X utf8`。

## 为什么 `apd_test_audit.py` 不住在 `quality/static/`

`check_ci_wiring.py` 的 `WIRE-1` 扫 `quality/static/*.py`，会自动检查「是否被 CI 引用」。放在那里就自动接线。

但 `apd_test_audit.py` 的职责是审计 Rust 测试，与 apd 源码强相关，放 `tools/` 更符合目录语义。代价是必须**手工**在 `apd.yml` 的 `on.push.paths` / `on.pull_request.paths` 里列上它：

```yaml
paths:
  - "tools/apd_test_audit.py"
```

不列的话，「改坏门禁本身不会重跑」—— 正是 `WIRE-1` 想消灭的静默失活，换个目录就重现。这是刻意的取舍，写在了 `docs/NEW-DOC-06-测试方案v0.1.md` 的引用块里。

## `apd.yml` 的三个测试步

`cargo check` **只类型检查 lib 与 bin 目标**，`#[cfg(test)] mod tests` 与 `apd/tests/*.rs` 不在其检查范围内。所以在 `aef9c78` 之前，apd 的 138 条测试**既没被执行过，也没被编译过**。

现在：

```yaml
- name: Host syntax check
  run: cargo check --locked

- name: Unit tests (host)
  run: cargo test --locked

- name: Test split gate (tools/apd_test_audit.py)
  run: |
    set -euo pipefail
    GATE=../tools/apd_test_audit.py
    [ -f "$GATE" ] || { echo "::error::缺 $GATE（单测可跑性门禁不可缺）"; exit 1; }
    python3 "$GATE" --self-test
    python3 "$GATE" --gate --root ..
```

`../` 前缀与显式 `--root ..` 都是必需的 —— job 的 `defaults.run.working-directory` 是 `apd`，不写会去找 `apd/apd/src` 报 0 tests。

CI 实测：`test result: ok. 138 passed; 0 failed; 0 ignored; finished in 2.01s`。

## 分类器踩过的三个坑（写进脚本注释了）

`apd_test_audit.py` 要把 138 条测试分成 `host` / `device` / `android-only`。判断依据是测试体里有没有出现设备相关的标识符。三次修正：

1. **按整段子串匹配** → 报 `117 host / 21 device`。**错**：`Path::new("/data/adb/sproot/key")` 只是路径运算的输入，完全不碰真实文件系统。逐条查证后 21 条里 20 条是纯逻辑。
2. **剥离字面量和注释后再匹配** → `136 host / 2 device`。但 `Command::new(` 这个标识把 `daemon.rs::killed_session_still_returns_collected_output` 误判成 device —— 它跑的是 `/bin/sh -c "echo BEFORE-KILL; sleep 60"`，在 Linux 上完全成立，且是**唯一验证 drain/kill 路径**的测试。删掉这个标识 → `137 host / 1 device`。
3. **生命周期 `&'static` 必须特判** —— 否则剥离器把 `'` 当成字符字面量开头，会吃掉后续整段代码。判据是 `src[i+2] == "'"`（单字符）或 `src[i+1] == "\\"`（转义）才算字面量。

唯一剩下的 device 是 `deploy.rs::avb_probe_works_on_a_real_block_device`，它自带守卫：

```rust
if !loop_device_available() {
    eprintln!("SKIP … no /dev/loop* in this environment — the block-device path is NOT covered by this run");
    return;
}
```

→ 在 CI 上降级为「**未覆盖**」，不是「通过」。

## 本机跑什么

```bash
python -X utf8 tools/check.py          # 一键跑全部 Kotlin 侧检查，提交前必跑
python -X utf8 quality/static/check_ci_wiring.py
python -X utf8 quality/static/check_builtin_assets.py --self-test
python -X utf8 tools/apd_test_audit.py --gate
```

`tools/check.py --fast` 跳过最慢的 `miuix_params`。

完整的验证清单与当前输出见 [06-verification.md](06-verification.md)。
