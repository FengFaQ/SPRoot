# SPRoot 工具脚本

本机**禁止编译**（项目规则），所有 Gradle 构建只走 GitHub Actions。
这里的纯 Python 脚本承担两件事：**替代 `gradle check` 做推前自检**，以及
**可靠地与 GitHub 交互**（推送 / 看构建 / 取失败日志 / 核对原生二进制锁定表）。
它们不启动 JVM、不占内存，秒级完成。

## 脚本一览

### 静态检查（离线，秒级）

| 脚本 | 作用 | 何时跑 |
| --- | --- | --- |
| `ktlib.py` | 公共库：UTF-8 读写、Kotlin 文件遍历、符号抽取、禁用符号表 | 被其它脚本 import |
| `kt_audit.py` | 三项硬检查：禁用符号 / 工程内 import 可解析 / miuix Symbol 图标存在 | 每次改完 UI 代码 |
| `miuix_params.py` | 从 miuix AAR 的 Kotlin metadata 提取**真实形参名**，校验具名参数 | 每次调用 miuix composable 后 |
| `miuix_arg_types.py` | 校验 miuix 具名参数的**类型**（名字对、类型错的组合），带 `--self-test` | 给 miuix composable 传 `Color` / `*Defaults` 工厂后 |
| `kt_missing_imports.py` | 近似 `Unresolved reference` 检查 | 新增/删除 import 后 |
| `kt_local_fn_order.py` | 局部函数**调用早于声明**检查（Kotlin 硬错误，语法/import 两个检查都抓不到），带 `--self-test` | 移动/插入局部函数后 |
| `kt_fix.py` | **机械修复器**：`.intValue` 残留 / 嵌套类型写成 `Outer.Inner.X` / 缺 `layout.*` import / import 包路径写错 | CI 报出低级错误后，一次批量改完 |
| `kt_api_args.py` | KSU ↔ SPRoot 同名函数具名参数差集 | 移植新页面时 |
| `kt_outline.py` | Kotlin 结构大纲：顶层声明 / `@Composable` 签名 / UI 调用树，`--diff` 对比 KSU 与 SPRoot 的组件用量差 | 移植时先看骨架，不必整文件读完 |
| `kt_refs.py` | 反查符号引用：`--summary` 出「声明 N / 引用 M」，`--ref-only` 只看调用点 | 删死代码或迁函数前确认没人用 |
| `miuix_api.py` | `javap` 直查某个类/内部类的成员（枚举值、默认值常量、方法重载） | `miuix_params.py --fn` 查不到的场合 |
| `check.py` | 一键跑上面全部（`--fast` 跳过 miuix_params） | **提交前必跑** |
| `apd_test_audit.py` | 审计 apd 的 138 条 `#[test]`：137 条可在 Linux host 跑、1 条依赖真机；`--gate` 是 `apd.yml` 的硬门禁 | 改 `apd/src/**` 或 `apd/tests/**` 后 |

### 仓库 / CI（需要网络 + token）

| 脚本 | 作用 |
| --- | --- |
| `gh.py` | `push` / `fetch` / `runs` / `watch` / `logs`。用凭据管理器里的 github.com token，避开 gh-proxy 的交互式凭据死锁 |
| `native_lock.py` | `list` / `verify` / `repin`：核对 `app/native.lock.json` 的 artifact 是否还在、sha256 是否漂移、run_id 是否指错 |
| `net_probe.py` | DNS → TCP → TLS → HTTP 四层连通性探测，区分链路故障层级 |
| `license_crlf_probe.py` | 区分 `check_licenses` 报的「CRLF 检出差异」与「真实上游漂移」（**门禁自身已内置 LF 归一化比对，此工具只在排查时用**） |

## 常用命令

```bash
# 提交前自检
python tools/check.py

# 推送 + 盯构建 + 取失败日志
python tools/gh.py push
python tools/gh.py watch --wait
python tools/gh.py logs                 # 自动选最近失败的运行
python tools/gh.py logs --step Fetch    # 只看某一步

# 原生二进制锁定表（CI 第一步就会校验它）
python tools/native_lock.py verify
python tools/native_lock.py repin --dry-run

# apd 单测能否在 CI（Linux host）跑：汇总 / 逐条 / 门禁 / 自检
python tools/apd_test_audit.py
python tools/apd_test_audit.py --list device
python tools/apd_test_audit.py --gate --root .     # 等价于 apd.yml 里的那步
python tools/apd_test_audit.py --self-test

# 只查单个 miuix 函数的真实形参（含全部重载变体）
python tools/miuix_params.py --fn GlassTopAppBar

# 查某个 miuix 函数的参数名 -> JVM 类型（排查 Argument type mismatch）
python tools/miuix_arg_types.py --fn ArrowPreference
# 全工程校验具名参数类型（名字对、类型错的组合）
python tools/miuix_arg_types.py

# 查枚举成员 / 内部类成员（javap 直查）
python tools/miuix_api.py 'SliderDefaults$SliderHapticEffect'
python tools/miuix_api.py GlassDialogDefaults --grep get

# 对比 KSU 原版与 SPRoot 移植版的组件用量，找出版式差距
python tools/kt_outline.py --diff \
  D:/dsh/KernelSU/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/settings/SettingsMiuix.kt \
  app/src/main/java/com/sproot/manager/ui/pages/SettingsPage.kt

# 删代码前确认没人引用（零引用会打印 [零引用，可安全删除] 并返回 1）
python tools/kt_refs.py --summary SectionCard InfoRow StatusBadge LogPanel
python tools/kt_refs.py --ref-only copyToClipboard maskSecret

# CI 报错后批量机械修复（先 --dry-run 看要改什么）
python tools/kt_fix.py int-value --dry-run
python tools/kt_fix.py enum-ref --outer SearchStatus --member Status
python tools/kt_fix.py layout-imports --files app/src/main/java/.../AuthPage.kt
python tools/kt_fix.py fix-import --old androidx.compose.foundation.focusRestorer \
                                 --new androidx.compose.ui.focus.focusRestorer
python tools/kt_fix.py add-import --symbol com.sproot.manager.ui.util.shouldShowSplitPane \
                                 --files app/src/main/java/.../BottomBar.kt
# ↑ add-import 必须带 --files：它默认全工程跑，会给每个 .kt 都加同一条 import
#   （实测误伤 53 个无关文件），所以未指定目标时脚本直接拒绝执行（退出码 2）。

# 网络出问题时定位到层
python tools/net_probe.py --port-scan
```

## 为什么需要 `miuix_params.py`

Kotlin 的具名参数在 JVM 字节码里**丢失**（`javap` 只能看到类型），但 miuix 的
`@Metadata` 注解保留了完整的 `C(Foo)N(param1,param2,...)` 签名表。本脚本直接读
这段元数据，因此能在编译前抓出「`GlassDropdownPreference` 的第二个参数叫
`onSelectedIndexChange` 而不是 `onValueChange`」这类只有 CI 才会暴露的错误。

提取结果缓存到 `tools/.miuix_params.json`（已 gitignore，用 `--extract` 重建；
重建需要 JDK 跑一次 `javap`，日常校验只用缓存，不启动 JVM）。

同一个 composable 可能有多份重载（例如 `GlassTextField` 既有 `state:` 版也有
`value:/onValueChange:` 版），缓存里按函数名保存**全部变体**，校验时只要命中任一
变体就算合法——早期只留最长签名，会把 `state = field` 误判成非法参数。

## 为什么需要 `gh.py` 而不是裸 `git push`

`origin` 指向 `https://gh-proxy.org/https://github.com/FengFaQ/SPRoot.git`。
裸 `git push origin main` 会让 git 向 **gh-proxy.org** 索取凭据，而凭据管理器里只有
github.com 的条目 → 在无人值守环境里弹 GUI 提示并**永久挂起**（2026-12-09 实测：
600 秒无任何输出）。`gh.py push` 改为直连 github.com，用 `http.extraheader` 注入
token，既不交互，也不把 token 写进 `.git/config`。

## 为什么需要 `native_lock.py`

`app/native.lock.json` 用 `<run_id> + artifact 名` 定位三个原生二进制，CI 在编译前
第一步就按它下载并校验 sha256。任何 component 的 `run_id` 指错、或 artifact 过期被
清理，构建就直接挂在「Fetch pinned native libs」，且报错完全不提版本与 sha。

真实案例（2026-12-09）：`magiskboot` 的 `run_id` 被钉在 `42488321400`——那是
**engine-arm64** 工作流的一次运行，根本不产出 magiskboot。正确的 run 是
`43539470760`。`native_lock.py verify` 会先按 lock 的 run 找，找不到就回退到仓库内
同名未过期 artifact，下载后比对 sha256/size；`repin` 在 sha 一致时自动改写 `run_id`，
`--dry-run` 只报告不动文件。**sha 不一致时它不会自动改**——那意味着上游重建了二进制，
必须人工确认后再更新 lock。

## 为什么需要 `kt_fix.py`

禁编译环境下，CI 一轮反馈要几分钟，而它报的错误里有大半是**纯机械**的：
`var x by remember { mutableIntStateOf(0) }` 之后还写 `x.intValue`（委托后已是 `Int`）、
把顶层枚举写成 `SearchStatus.Status.EXPANDED`（`Status` 是顶层类型）、漏
`androidx.compose.foundation.layout.fillMaxWidth`、把 `focusRestorer` 记成
`androidx.compose.foundation.focusRestorer`（实际在 `androidx.compose.ui.focus`）。
这些改动一行判定一个，不需要看上下文，所以交给脚本一次改完，避免改一处推一次。

脚本**只做可判定的机械变换**，判不了就跳过并报告：`layout-imports` 对
`offset/size/width/height/padding` 这类极易与局部变量重名的名字，要求同时满足
「无同名 `val/var/fun` 声明」且「以 `.xxx(` 扩展形式出现」才补；对
`only/union/exclude` 则完全不自动补（`app.exclude` 是属性不是 WindowInsets 运算符，
自动补会误伤）。所有子命令都支持 `--dry-run`。

`add-import` 是唯一会**改写所有命中文件**的子命令，因此加了强制守卫：不带 `--files`
就拒绝执行。这条守卫来自一次真实事故 —— 没给 `--files` 时它按默认全工程遍历，
把 `top.yukonga.miuix.kmp.icon.symbol.Play` 塞进了 53 个与 UI 无关的文件
（`Elf.kt`、`AppLog.kt` 等），只能靠 `git checkout --` 按白名单批量还原。

## 为什么需要 `kt_local_fn_order.py`

2026-12-09 的真实事故：给 `ModulesPage.kt` 加「撤销卸载 / 运行 action」时，两个**局部函数**
被写在了 `return` 之后（详情页分支之后），而详情页的
`onUndoUninstall = { undoUninstallModule(detail) }` 在它之前。Kotlin 的局部函数**没有提升**，
必须先声明后使用 —— 于是 CI 真编译报 `Unresolved reference 'undoUninstallModule'.`。
而 `check_kt_syntax.py` 只看括号配平、`kt_missing_imports.py` 只匹配大写开头的调用（避开
枚举常量的海量误报），两个都放行了。

脚本用 `kt_outline.parse_decls` 划出顶层 `fun` 的行区间，只在**同一个顶层 fun 体内**比较
「调用行 < 声明行」。三条关键去噪：① 有同名顶层声明则放行；② 前面是 `.` 的（`obj.name(`）
不算；③ 缩进 > 0 但不在任何顶层 fun 体内的 `fun` 是 `class`/`object` **成员函数**（顺序无关），
整条跳过 —— 少了第 ③ 条会误报 8 条（`BgEffectPainter`、`BgEffectModifier`、`HomePage` 的
companion object）。`--self-test` 用 4 个内置样本（1 负 3 正）验证检查器本身。

## 为什么需要 `kt_refs.py`

删死代码最怕「看着没人用、其实某个页面 import 了」。`Select-String -Path 'a/**/*.kt'`
在 Windows PowerShell 里不通配递归目录，`grep -r` 又不在本仓库工具链里，
所以单独写一个：既区分**声明**与**引用**（否则 `fun maskSecret(...)` 自己那行会被算成引用，
永远删不掉），又只排除标识符中间的情形（`myMaskSecret` 不算，但 `context.maskSecret(...)`
这种成员/扩展调用必须算——最初的 `(?<![\w.])` 写法正是把后者漏掉了）。

`--ref-only` 模式下一个引用都没有时返回退出码 1，方便脚本判断「能不能删」。

## 为什么需要 `miuix_arg_types.py`

2026-12-09 的真实事故：给设置页的「卸载 AP」行标红时写了
`ArrowPreference(titleColor = colorScheme.error)` —— **参数名合法**（`titleColor` 确实是
`ArrowPreference` 的形参），`miuix_params.py` 因此放行，但 CI 真编译报

```
Argument type mismatch: actual type is 'Color', but 'BasicComponentColors' was expected.
```

miuix 的 `titleColor` / `summaryColor` 类型是 `BasicComponentColors` 这种**包装结构**
（内部是 `color` + `disabledColor` 两个 `long`），不是 `Color`。正确写法：
`BasicComponentDefaults.titleColor(colorScheme.error)`。

脚本用 `javap -v` 的方法块把两侧对齐：`descriptor: (JVM 类型描述符)` 给出类型序列，
Compose 编译器写进 `Code` 的 `C(Foo)N(参数名,…)` 给出名字序列，两者实参数量相等即可 zip 成
「参数名 -> 类型」。

只判两类**确定错**的组合（Kotlin 源里没有类型信息，全量推导不现实）：
① 期望 `*Colors` 包装类型却传了裸 `Color`（`colorScheme.x` / `Color(...)` / `Color.White`）；
② 期望 `Color`（JVM `J`）却传了 `*Defaults.xxx(...)` 这类返回包装类型的工厂。两类互为镜像。

**两个必须踩过的坑**（都写在代码注释里，`--self-test` 保证不回退）：
- 方法头正则必须允许 `-`：带默认值的 composable 被编译器改写成
  `BadgedBox-eopBjH0(...)`，`\w+` 匹配不到 → 块边界错位 → 把上一个方法的 `N(...)`
  与下一个方法的 `descriptor` 配对（实测 65 个全部错位、只剩 3 个碰巧对）。
- 函数名必须取 `C(basename)N(...)` 里的 basename（`-` 之前），不能用方法头名字；
  且只能匹配 `C(<本函数名>)N(...)`，不能取块内第一个 —— 一个 public 方法块里还夹着
  它的 `private $lambda$N` 方法，里面也有 `C(..)N(..)`。

修复后从 3 个 composable 提升到 **167 个 composable / 224 个重载签名**，全工程 66 个文件
0 问题。缓存 `tools/.miuix_arg_types.json` 已 gitignore，用 `--extract` 重建（需 JDK）。
**注意：CI 没有 gradle 缓存，所以这个检查只在本地跑，没有接进 `ci-static.yml`。**

## 为什么需要 `apd_test_audit.py`

`apd.yml` 原先只有 `cargo check` ×2 + `cargo build --release`，全仓 workflow 里
`cargo test` **零命中**。而 `cargo check` 只类型检查 lib 与 bin 目标，
`#[cfg(test)] mod tests` 与 `apd/tests/*.rs` **不在其中** —— 也就是说 apd 的
138 条测试**从未在 CI 编译过一次**。测试全绿和测试从没跑过，在报告里长得一模一样。

`cargo test` 现已进 CI（`Unit tests (host)` 步）。但「加了」不等于「绿」：它跑在
Linux host 上，任何一条真碰硬件/root 的测试都会让它红，而这类测试最容易被无意中
加进来。本脚本把这件事变成结构化契约，分三类：

| 分类 | 含义 |
| --- | --- |
| `host` | 纯逻辑：纯函数、`std::env::temp_dir()` 临时目录、内存 IO、假 lookup 闭包 —— **CI 真正覆盖到的部分** |
| `device` | 真碰硬件/root（`/dev/loop*`、`libc::`、`getprop(…)`、`setfattr`），CI 上会失败或不可靠，必须登记在 `EXPECTED_NON_HOST` |
| `android-only` | 只在 `target_os = "android"` 下编译，host 上不存在 |

`--gate` 做**双向**断言：新加一条碰真机的测试而没登记 → 红；把一条旧测试修成
host 而忘了删登记 → 也红。单向白名单会腐化成「永远绿」。

**分类器踩过的三个坑**（「剥字面量」之所以是必需的）：

1. `/data/adb/sproot/key` 出现在字符串字面量里时只是**路径运算的输入**
   （`Path::new(...)` 再比 `tmp_sibling` 的结果），根本不碰文件系统。第一版按整段
   子串匹配，把 21 个纯逻辑测试误判成依赖真机。所以现在先剥字符串/字符字面量与
   注释，再在**代码**里找真实环境调用。
2. `Command::new(` 曾被当作设备标记，误伤了
   `daemon.rs::killed_session_still_returns_collected_output`（跑 `/bin/sh -c
   "echo; sleep 60"`）—— 它是唯一验证 drain/kill 的测试。**不是 `Command::new`
   本身，而是被跑的目标程序**才决定是否碰设备。
3. **生命周期 `&'static` 必须特判**，否则 `'` 会被当成字符字面量的开头，剥离器
   从那里开始吃掉整段代码（表现为括号配平失败、分类全错）。

唯一登记的 `device` 项是 `deploy.rs::avb_probe_works_on_a_real_block_device`：
它用 loop device 挂合成 AVB 镜像，因为生产代码读的是 block device（`st_size=0`），
只写普通文件永远测不到「`len < AVB_FOOTER_SIZE` 恒成立」这个曾把 `avb_ok`
变成不可达的 bug。CI 无 `/dev/loop*` 时它 `eprintln!("SKIP … NOT covered")` 后
返回 —— 是「未覆盖」，不是「通过」。

> **它为什么住在 `tools/` 而不是 `quality/static/`**：`check_ci_wiring.py` 的
> WIRE-1 只扫 `quality/static/*.py`。放进那里会被自动接线；放进 `tools/` 就必须
> 在 `apd.yml` 的 `on.push.paths` 里**手工**列出（已列 `tools/apd_test_audit.py`），
> 否则「改坏门禁本身不会重跑」—— WIRE-1 想消灭的静默失活，换个目录就会重现。

## 环境

- Python 3.12（`C:\Users\admin\AppData\Local\Programs\Python\Python312\python.exe`）
- 中文输出需 `$env:PYTHONIOENCODING='utf-8'` 或加 `python -X utf8`
- `miuix_params.py --extract` 额外需要 JDK：`D:\dsh\.111\toolchain\jdk\jdk-21.0.13.1+2`
- miuix API 全量转储（供人工 grep）在 `D:\dsh\.111\tmp\miuix-api.txt`
