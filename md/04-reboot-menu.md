# 主页顶栏的重启菜单

> 提交：`db5c731`（功能）、`9058faa`（修门禁假绿）、`7f20d53`（文档）
> 设计契约：`docs/UI-PORT-CONTRACT.md` §3 / §5 / §7

## 为什么做这个

`m00002` 的第一半是「先复刻 KernelSU UI」，那么版式差异就是待办。

KSU 主页顶栏右侧只有**一个**按钮：`RebootListPopupMiuix()` —— `GlassMenuButton(icon = MiuixIcons.Symbol.Close2.toImageVector(), contentDescription = reboot)`，点开是重启目标列表。

SPRoot 原来是「更多操作」菜单（刷新状态 / 修补内核），**没有任何重启入口**。它既没有 `android.permission.REBOOT`、也没有 apd 侧的 reboot 子命令，用户想重启只能自己按电源键。

## apd 侧确认：没有重启能力

先确认了不能指望后端：

- `apd/src/cli.rs` 的 `enum Commands` 无 reboot 变体。
- 对 `apd/**/*.rs` 与 `*.sh` 全文 grep `soft-reboot|soft_reboot|powerctl|svc power|/system/bin/reboot` → **零命中**。
- `run_root_exec`（`apd/src/cli.rs:587-650`）是纯 argv 透传：非 root → `exit(125)`，空 argv → `exit(2)`，`Command::new(&argv[0]).args(&argv[1..])` + `process_group(0)` + `pre_exec` 里先 `selinux::setcon_raw` 再 `setgid/setuid`。

所以结论是：**重启只能靠客户端用 `ApdClient.rootExec` 直接 exec 系统二进制**。这不是给后端加能力，是调 Android 原生命令，不违反 `m00002`。

用到的三个二进制：

| 路径 | 用途 |
|---|---|
| `/system/bin/svc` | `power reboot [reason]` —— 主路径 |
| `/system/bin/reboot` | `[reason]` —— 兜底 |
| `/system/bin/input` | `keyevent 26` —— Recovery 前的电源键伪装 |

## 实现：`core/Reboot.kt`（103 行）

```kotlin
object Reboot {
    data class Option(val label: String, val reason: String)

    fun supportsUserspace(context: Context): Boolean =
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.let { @Suppress("DEPRECATION") it.isRebootingUserspaceSupported } ?: false

    fun options(context: Context): List<Option> = buildList {
        add(Option("重启", ""))
        if (supportsUserspace(context)) add(Option("用户空间重启", "userspace"))
        add(Option("重启到 Recovery", "recovery"))
        add(Option("重启到 Bootloader", "bootloader"))
        add(Option("重启到 Download", "download"))
        add(Option("重启到 EDL", "edl"))
    }

    fun commandFor(reason: String): List<String> =
        if (reason.isEmpty()) listOf(SVC, "power", "reboot")
        else listOf(SVC, "power", "reboot", reason)

    fun fallbackCommandFor(reason: String): List<String> =
        if (reason.isEmpty()) listOf(REBOOT_BIN)
        else listOf(REBOOT_BIN, reason)
}
```

### 空 reason 不能多传一个空参数

KSU 走 shell 拼字符串：

```bash
/system/bin/svc power reboot $reason || /system/bin/reboot $reason
```

`$reason` 为空时自然塌陷，命令只有 3 个参数。而 SPRoot 走 argv 数组 —— 传 `listOf(SVC, "power", "reboot", "")` 会真的多一个空字符串参数，某些 Android 版本会把它当 reason。

所以 `commandFor("")` 返回 3 元素列表，`commandFor("recovery")` 返回 4 元素。

### Recovery 的电源键伪装

KSU 在 recovery 前跑一句：

```kotlin
if (reason == "recovery") { ShellUtils.fastCmd(shell, "/system/bin/input keyevent 26") }
```

`KEYCODE_POWER = 26`，注释写的是「掩盖 "Factory data reset"」。SPRoot 照抄，但**失败只 warn 不阻断**（伪装失败不该让重启失败）：

```kotlin
if (reason == "recovery") {
    ApdClient.rootExec(command = listOf(INPUT_BIN, "keyevent", "26"), timeoutSec = 10)
        .let { if (!it.ok) AppLog.warn(TAG, "电源键伪装失败（不阻断重启）：${it.stderr.trim()}") }
}
```

### 主命令 + 兜底

```kotlin
val primary = ApdClient.rootExec(command = commandFor(reason), timeoutSec = 20)
if (primary.ok) return Outcome(true, "已下发重启", attempts)
val fallback = ApdClient.rootExec(command = fallbackCommandFor(reason), timeoutSec = 20)
```

两个都失败才返回 `ok = false`，并把两次的错误一起放进 `message`，方便用户在日志里定位（`svc` 被裁掉 / SELinux 拒绝 / 权限不足，表现不同）。

失败时 `AppLog.error(TAG, "重启失败（reason=…）：${attempts.joinToString("；")}")`。

## 实现：`ui/components/RebootMenu.kt`（108 行）

顶栏按钮 + 确认对话框。

```kotlin
@Composable
fun RebootMenuButton(modifier: Modifier = Modifier) {
    val options = remember(context) { Reboot.options(context) }
    var pending by remember { mutableStateOf<Reboot.Option?>(null) }
    var busy by remember { mutableStateOf(false) }

    GlassMenuButton(
        icon = MiuixIcons.Symbol.Close2.toImageVector(),
        contentDescription = "重启",
        modifier = modifier,
        tint = colorScheme.onBackground,
    ) { dismiss ->
        options.forEach { option ->
            GlassPopupItem(text = option.label, onClick = { dismiss(); pending = option })
        }
    }

    ConfirmDialog(
        show = pending != null,
        title = pending?.label ?: "",
        message = pending?.let(::warningFor),
        confirmText = "重启",
        onConfirm = { /* Thread { Reboot.reboot(...) } */ },
        onDismiss = { pending = null },
    )
}
```

三点说明：

1. **`Close2` 图标** —— 与 KSU 一致。`docs/UI-PORT-CONTRACT.md:87-125` 的权威清单里已确认该 Symbol 存在。
2. **一定要确认对话框** —— 六个 reason 里四个是破坏性的（recovery / bootloader / download / edl）。`warningFor()` 给每个分支写不同提示，EDL 写的是「除非你明确知道在做什么，不要继续」。
3. **失败才 Toast** —— 成功时重启就发生了，弹 Toast 反而看不到。

线程模型跟设置页的「内置组件」一致：`Thread { … }.start()`，结果用 `Handler(Looper.getMainLooper()).post { Toast… }` 回主线程（Toast 必须在主线程）。

## `HomePage.kt` 的改动

`TopBar` 的 `actions` 从单个按钮改成 `Row`：

```kotlin
actions = {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RebootMenuButton()
        GlassMenuButton(icon = MiuixIcons.Symbol.MoreCircle.toImageVector(...), ...) {
            dismiss -> GlassPopupItem("刷新状态") { … }; GlassPopupItem("修补内核") { … }
        }
    }
}
```

### 为什么保留「更多操作」

KSU 只有一个按钮，SPRoot 有两个 —— 这是**有意的差异**，KDoc 里写了理由：

> KSU 主页的刷新靠下拉 / 进入页面自动拉取，SPRoot 是手动线程刷新（`HomeSnapshot.load` 起独立 Thread 采集 Keystore/dlopen/ELF），去掉「刷新状态」就没有手动刷新途径了。KSU 也确实没有下拉刷新（`HomeMiuix.kt` 全文 grep `efresh|pull|PullTo` 零命中）。

## 刻意不做的两件事

### 1. 没有软重启（soft reboot）

KSU 的 `soft_reboot` 走 `ksud soft-reboot`：

```rust
// userspace/ksud/src/soft_reboot.rs:151
pub fn soft_reboot() -> Result<()> {
    ksucalls::ensure_uapi_version_matched()?;
    utils::daemonize_with(true, || { switch_mnt_ns(1)?; chdir("/")?; Ok(()) })?;
    reset_boot_completed();
    run_stage("emulated-soft-reboot", ScriptWait::Until(...))?;
    Waitsys::spawn()?;
    wait_for_signal(1, WAITSYS_READY_TIMEOUT)?;
    Command::new("stop").status()?;
    wait_for_signal(2, WAITSYS_STOP_TIMEOUT)?;
}
```

它依赖三样 SPRoot 没有的东西：`Waitsys`（一个自建的双阶段信号守卫）、`resetprop` 等待 `sys.boot_completed` 回 0、以及阶段脚本重跑机制。

**降级成普通重启就是假入口** —— 用户点「软重启」期望热重启，实际拿到一次冷重启，而且状态还变了。这与仓库铁律「失败必须可见、不得假成功」冲突。所以选项列表里没有它。

### 2. 不申请 `android.permission.REBOOT`

有了它可以直接 `PowerManager.reboot()`，不需要 root。但：

- 它是 `signature|privileged` 权限，普通 App 拿不到，申请了也只是清单里多一行。
- 更重要的是 SPRoot 的设计前提是「**root 是唯一特权入口**」（`docs/NEW-DOC-06-测试方案v0.1.md` 的 B-10），所有特权动作都经 `apd root-exec`，便于审计（`auth_log.jsonl` 有记录）。

走 `rootExec` 的副作用是每次重启都会在授权日志里留一条 —— 这正是想要的。

## 顺带修的门禁假绿

`db5c731` 的 `Build SPRoot Manager APK` **失败了**：

```
app/src/main/java/com/sproot/manager/core/Reboot.kt
  124:1  错误  Syntax error: Unclosed comment.
```

原因是 `Reboot.kt` 的 KDoc 里写了 `` 扫 `apd/**` 零命中 ``。Kotlin 块注释**可嵌套**：`/**` 开第 1 层，`apd/**` 开第 2 层，结尾 `*/` 只关到第 1 层 → 文件剩余部分全在注释里。

而同一次提交的 `ci-static` **是绿的** —— `check_kt_syntax.py` 进入块注释时只设 `in_block_comment = True`，从没把 `block_depth` 置 1。

修法与教训见 [03-quality-gates.md](03-quality-gates.md) 的「铁的规则二」。`9058faa` 修完，`Reboot.kt:11` 的注释也顺手改成不含 `/**` 的写法（否则门禁修好后会自己拦下自己）。

## CI 结果

| 提交 | 工作流 | run | 结论 |
|---|---|---|---|
| `db5c731` | ci-static | 48479157799 | success |
| `db5c731` | Build SPRoot Manager APK | 48479158002 | **failure**（`Unclosed comment`） |
| `9058faa` | ci-static | 48480303195 | success |
| `9058faa` | Build SPRoot Manager APK | 48480303257 | success |
| `9058faa` | Release automation | 48480620403 | success |
| `7f20d53` | ci-static | 48480945793 | success |

## 未验证

真机上还没点过这六个选项。需要确认的事项：

- `svc power reboot` 在目标机型（魅族 21 / Android 16）上是否需要额外的 SELinux 上下文（root-exec 默认继承 `su` 的域）。
- `download` / `edl` 在该机型上是否真的存在对应模式 —— 不存在的话 `svc` 会返回非 0，用户会看到失败提示并落日志（这是预期的降级行为，不是静默失败）。
