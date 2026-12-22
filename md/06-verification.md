# 验证记录

> 采集时间：2026-12-10 20:28（HEAD = `7f20d53`）
> 本机环境：Windows，`core.autocrlf=true`，**禁一切编译**（Gradle / Cargo 只走 GitHub Actions）

## 一、本机可跑的全部验证

### 一键（提交前必跑）

```bash
python -X utf8 tools/check.py
```

当前输出（末 12 行）：

```
扫描 69 个文件，已知外部符号 474 个
== 可疑未解析引用 ==
  OK

>>> kt_local_fn_order.py
kt_local_fn_order: 69 Kotlin file(s), 0 problem(s)
============================================================
全部通过——可以提交，交给 GitHub Actions 编译
```

`tools/check.py --fast` 跳过最慢的 `miuix_params`。

### 质量门禁逐个

| 命令 | 当前输出 |
|---|---|
| `python -X utf8 quality/static/check_ci_wiring.py` | `汇总：FAIL=0` / `判定：PASS —— 所有质量门禁均已接线且不会静默失活` |
| `python -X utf8 quality/static/check_kt_syntax.py` | `check_kt_syntax: 69 Kotlin file(s), 0 problem(s)` |
| `python -X utf8 quality/static/check_builtin_assets.py` | `[ok] neozygisk v2.4 2401208 B sha256=93a1425c67bb…` / `[ok] mountify v2.0.5 554882 B sha256=2b1850e73bfb…`（两条都带 `zip 内 module.prop / customize.sh / 注入点 均与清单相符`）/ `check_builtin_assets: 2 component(s), 0 problem(s)` |
| `python -X utf8 quality/static/check_licenses.py` | `[PASS] upstream-size:engine/src/patch_do_execve.h: 文档记录 1119 B / 实际 1152 B（LF 归一化 1119 B）` … `RESULT: ALL PASS` |
| `python -X utf8 quality/static/check_error_codes.py` | `汇总：PASS=5 WARN=0 FAIL=0` / `判定：PASS（G-04 静态可核通过）` |
| `python -X utf8 quality/static/check_module_json_schema.py` | `[PASS] MJ5:v11-present v1.1 增补键 ['metamodule', 'remove', 'action'] 三侧齐备` / `判定：PASS（5 项断言全绿）` |
| `python -X utf8 quality/static/_probe_gate_strength.py` | `汇总：10 个用例，0 个不符合预期` / `判定：PASS —— 5 个无自检门禁均在坏样本上变红、在好样本上放行` |
| `python -X utf8 tools/apd_test_audit.py` | `android-only 0 (0%)` / `结论：137/138 可在 Linux host 跑，1 条依赖真机/root，0 条只在 android target 下编译。` |

### 自检（`--self-test`）

| 命令 | 当前输出 |
|---|---|
| `check_builtin_assets.py --self-test` | `汇总：17 个用例，0 个不符合预期` / `RESULT: SELF-TEST PASS（正样本绿、16 个坏样本各自在预期断言上变红）` |
| `check_apk_payload.py --self-test` | `RESULT: SELF-TEST PASS（正样本绿、12 个坏样本各自在预期断言上变红）` |
| `check_kt_syntax.py --self-test` | `汇总：7 个用例，0 个不符合预期` / `RESULT: SELF-TEST PASS（正样本干净、坏样本各自被抓）` |
| `check_apd_capabilities.py --self-test` | `RESULT: SELF-TEST PASS（正样本全绿、6 个坏样本各自在预期断言上变红）` |
| `check_licenses.py --self-test` | `RESULT: SELF-TEST PASS（正样本绿、3 个坏样本各自在预期断言上变红）` |
| `tools/apd_test_audit.py --self-test` | `RESULT: SELF-TEST PASS（门禁会红、清单会双向校验、分类器不误判）` |
| `tools/apd_test_audit.py --gate` | `RESULT: PASS（138 条测试，除登记在案的 1 条外全部可在 host 上跑）` |

注意：`check_apk_payload.py` 不带参数直接跑会报 `::error::需要 APK 路径（或 --self-test）` + `exit 2` —— 这是**正确行为**（它要验的是构建产物，本机没有 APK），不是门禁坏了。

## 二、只能走 CI 的验证

### apd 单测（138 条）

```bash
python tools/gh.py logs 48462551522 --step "Unit tests"
```

实测：

```
test result: ok. 138 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 2.01s
```

集成测试 `apd/tests/version_flag.rs`：

```
test version_flag_is_apatch_compatible ... ok
1 passed; 0 failed
```

其中 `daemon::tests::killed_session_still_returns_collected_output` 也 ok —— 证明 `/bin/sh` 在 `ubuntu-latest` 上存在，drain/kill 路径真实被覆盖。

### APK 编译

只有 `Build SPRoot Manager APK` 能验证 Kotlin 能不能编译。本机 `tools/check.py` 拦的是**已知错误族**（语法、签名、import、局部函数顺序、miuix 参数名/类型），不是编译器。

`db5c731` 那次 `Unclosed comment` 正是本机检查器漏掉、CI 抓到的例子 —— 教训见 [05-lessons.md](05-lessons.md) 形态 3。

### 当前 CI 状态

最近三次提交全部绿：

| 提交 | 工作流 | run |
|---|---|---|
| `9058faa` | Build SPRoot Manager APK | 48480303257 |
| `9058faa` | ci-static | 48480303195 |
| `9058faa` | Release automation | 48480620403 |
| `7f20d53` | ci-static | 48480945793 |

完整 23 行 CI 表见 [01-session-2026-12-10.md](01-session-2026-12-10.md)。

## 三、用过的命令速查

```bash
# 推送（直连常失败，自动回退 gh-proxy）
python tools/gh.py push

# 看最近运行
python tools/gh.py runs

# 等所有在跑的完成
python tools/gh.py watch --wait

# 看某个 run 的日志（--step 按关键词过滤）
python tools/gh.py logs <run_id> [--all] [--step <关键词>]

# 只看失败步骤的诊断（编译错误就靠这个）
python tools/gh.py errors <run_id>

# 拉取远端
python tools/gh.py fetch
```

注意：`tools/gh.py logs --run <id>` 是**错误用法**（`--run` 不被识别），正确形式是位置参数 `logs <run_id>`。

```bash
# native 依赖锁版
python tools/native_lock.py list
python tools/native_lock.py verify
python tools/native_lock.py repin

# 网络探测（直连 github 失败时确认是网络还是仓库问题）
python tools/net_probe.py
```

## 四、写作与调试时的环境约定

### 一致使用 `-X utf8`

所有 Python 命令加 `-X utf8`。原因：门禁输出是中文，Windows 默认 cp936 会遇到编码问题（详见 [05-lessons.md](05-lessons.md) 形态 5）。

### 临时脚本必须落盘

PowerShell 内联 `python -c` 遇到以下内容一律 `ParserError`：

- 三引号 `''''`
- 正则里的单引号 `'`
- 方括号 `[` / `]`（被当成类型字面量：`Missing type name after '['`）
- 含中文的多行字符串（`The string is missing the terminator`）

所以：**必须写 `tools/_tmp_*.py` 再跑，用完 `Remove-Item -Force` 删除。** 这一轮反复验证了十几次。

PowerShell 侧的两个坑：

- `rm -f` → `Parameter cannot be processed because the parameter name 'f' is ambiguous`（PowerShell 没有 `-f`）。用 `Remove-Item -Force`。
- 没有 heredoc。`git commit -F - <<'EOF'` 会报 `Missing file specification after redirection operator`。改用写文件 + `git commit -q -F <file>`。
- `git commit -m "…[size]…"` 里的方括号会被当成类型字面量 → 提交消息含 `[]` 时一律走文件。

### 读大文件

`python -X utf8 -c` 打印指定行区间比 `read` 整个大文件省 token。但含引号/方括号的脚本必须落盘（见上）。

### 统计行数别用 `Get-Content`

写文档时要核对「某文件多少行」，`(Get-Content $f).Count` 会给出**偏小**的数值（本轮实测 `Reboot.kt` 报 103、实际 123；`check_builtin_assets.py` 报 829、实际 893）。以 `git diff --stat` 或

```bash
python -X utf8 -c "b=open('path','rb').read(); print(b.count(b'\n')+(0 if b.endswith(b'\n') else 1))"
```

为准。这类数字一旦写进文档就是形态 12（写死的统计数字必然腐化），核对时务必用可信来源。

## 五、还不能验证的（需真机）

`docs/ARCHIVE-2026-11-10.md` §6 剩下的全部是这类：

| 项 | 需要什么 |
|---|---|
| C′ 五项（`/dev` 挂载时机 / PAN·UAO uaccess / SELinux init 域写 `/dev` + exec apd / init 解析「原文+模板」拼接 / 开机稳定性） | 刷入修补后的 boot.img |
| 内置组件安装（`CONFIG_OVERLAY_FS=y` / Mountify 注入回读 / NeoZygisk `zygiskd` 起来） | 同上 |
| 首开闪退是否消失 | 同上 |
| 密钥 47 位迁移后的提权（125） | **必须重新修补 boot.img 并刷入一次** |
| 重启菜单六个选项 | 同上 |

这些没有一条能在本机或 CI 上完成。客户端能做的实现项已经清零。
