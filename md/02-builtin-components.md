# 内置组件安装流程（B 步）

> 提交：`f886be2`（主体）、`8baf86f`（清单对账）、`3449894`（zip 内部校验）
> 相关设计文档：`docs/NEW-DOC-04-客户端方案.md` §9.0B / §9.0C、`docs/UI-PORT-CONTRACT.md` §7

## 要解决的问题

SPRoot 依赖两个第三方模块才能真正「用起来」：

| 组件 | 版本 | 作用 | 许可 |
|---|---|---|---|
| NeoZygisk | v2.4（versionCode 289） | Zygisk 实现，让 Zygisk 模块能跑 | GPL-3.0 |
| Mountify | v2.0.5（versionCode 205） | 无需 overlayfs 的模块挂载（元模块） | Unlicense |

它们以**官方 release 原样 zip** 随 APK 分发在 `app/src/main/assets/builtin/`，用户不需要联网、不需要自己去 GitHub 找。

「A 步」是物料入仓（`3912a9a`，已完成），「B 步」是这份文档讲的**安装 + 注入**。

## 五步流程

逻辑全部在 `app/src/main/java/com/sproot/manager/core/BuiltinComponents.kt`（299 行）。

```
assets/builtin/<name>.zip
  ↓ ① 复制到 cacheDir
  ↓ ② validateZip + 大小校验 + sha256 校验   ← 任一步失败就删半成品
  ↓ ③ apd module install <zip> --json（超时 300s）
  ↓ ④ Mountify 专用：注入 MOUNT_DEVICE_NAME="APatch"
  ↓ ⑤ busybox cat 回读逐字比对
```

### ① 为什么先复制到 cacheDir

`assets.open()` 返回的 `AssetFileDescriptor` 是压缩流，`apd` 需要一个**真实文件路径**才能读 zip（它自己做 `ZipArchive` 解析 + 校验）。直接传 asset 名不行。

### ② 三重校验的顺序有讲究

```kotlin
val copy = File(context.cacheDir, assetName)
// 1) 复制
// 2) validateZip(copy)        —— 是不是合法 zip
// 3) 大小 == component.size   —— 防止截断
// 4) sha256(copy) == component.sha256 —— 防止内容替换
```

任何一步失败都先 `copy.delete()` 再返回失败 —— 否则下次安装会拿到上一次的半成品，用户看到的是「第一次失败、第二次说 id 冲突」这种无从下手的现象。

### ③ `apd module install` 会真跑 `customize.sh`

这一点最容易误判成「只是解压」。`apd/src/module.rs:207` 是 `Command::new(/data/adb/ap/bin/busybox)`，也就是说**模块自带的安装脚本会真的执行**。因此：

- 必须 `libbusybox.so` 已随 APK 部署到 `/data/adb/ap/bin/busybox`（`deploy.rs` step 3）。
- 超时必须给足：客户端用 **300s**（`ModuleRepository.install`），因为两个内置模块的 `customize.sh` 都要做文件搬运。

### ④ Mountify 的注入：改的是运行期副本

Mountify 的 `config.sh` 默认 `MOUNT_DEVICE_NAME="overlay"`。SPRoot 的挂载点设备名是 `APatch`（对齐 APatch 的约定），不改的话 Zygisk 侧按设备名 umount 找不到它 → 用户看到「模块装了但没生效」，全程无报错。

注入命令（**argv 数组，不经 `sh -c`**）：

```
/data/adb/ap/bin/busybox sed -i 's|^MOUNT_DEVICE_NAME=.*$|MOUNT_DEVICE_NAME="APatch"|' /data/adb/mountify/config.sh
```

改写的是 `/data/adb/mountify/config.sh`，即**运行期持久副本**；zip 里的原始文件一个字都不动（许可与「不修改第三方代码」的要求）。

**幂等性来源**：Mountify 的 `customize.sh` 只在 `config.sh` 缺失、或已装版本 `versionCode < 166` 时才搬运配置。所以重复安装不会把注入结果覆盖回去。

### ⑤ 回读确认

注入后跑 `busybox cat /data/adb/mountify/config.sh`，逐字比对 `MOUNT_DEVICE_NAME="APatch"` 是否真的在里面。不做这一步的话，`sed` 匹配不到（比如上游改了变量名）也会「成功返回」。

## ★ 顺带修的真机 bug：`$APATCH_VER_CODE`

模块脚本环境里的 `$APATCH_VER_CODE` 原本下发的是 `defs::VERSION_CODE`，而后者是构建号：

```rust
// apd/build.rs
VERSION_CODE = managerVersionEpoch(../version.properties) + git rev-list --count HEAD
```

当时 `git rev-list --count HEAD` = 179 → 实际下发 `179`。

两个内置模块的 `customize.sh` 对此的要求：

| 模块 | 判断 | 全仓当时的值 | 结果 |
|---|---|---|---|
| NeoZygisk | `-ge 10762` | 179 | **abort "! APatch version is too old!"** |
| Mountify | `! $APATCH_BIND_MOUNT && -lt 11170` | 179 | **abort "[!] Installation aborted!"** |
| Mountify | `-ge 11170` 才 `mv post-fs-data.sh metamount.sh` | 179 | 拿不到元模块路径 |

也就是说：**两个内置组件在真机上 100% 装不上，而单测与所有门禁都是绿的** —— 因为没有任何断言覆盖「脚本环境变量的语义」。

修法：新增独立常量，与构建号彻底解耦。

```rust
// apd/src/defs.rs
pub const APATCH_SCRIPT_VER_CODE: &str = "11170";
```

11170 是同时满足「不 abort」与「进元模块模式」的最低值。

同时补单测 `apd/src/module.rs::script_env_reports_apatch_ver_code_not_build_number`，钉住「脚本环境的值 ≥ 11170 且**不等于** `VERSION_CODE`」。

### 两套兼容面，不要混

| 兼容面 | 消费方 | 值 | 常量 |
|---|---|---|---|
| `apd -V` / `su -v` | 外部 Zygisk 实现（NeoZygisk 解析 `apd <int>`） | **10762** | `defs::APATCH_COMPAT_VERSION_STR` |
| `$APATCH_VER_CODE` | 模块 `customize.sh` | **11170** | `defs::APATCH_SCRIPT_VER_CODE` |

这两个数不一样是**故意的**：前者是「对外宣称兼容哪个 APatch 版本」，后者是「让模块脚本以为自己在什么环境」。混用会重新引入上面那个 bug。

## UI：设置页的「内置组件」卡

位置在「AP 部署」与「Zygisk 组件」之间（`SettingsPage.kt` :436-531）。为什么放这儿：Zygisk 的空态文案写「到**上方**「内置组件」安装 NeoZygisk」，物理顺序必须与文案一致。

结构：

- `BasicComponent(title = "内置组件", summary = …)` —— summary 三态：有结果则「已安装：…」/「失败：…」，安装中则「安装中：<组件名>」，否则默认说明。
- `BuiltinComponents.COMPONENTS.forEach { … ArrowPreference(…) }` —— 每个组件一行，标题 `"<name> <version>"`，副标题 `"<license> · <size> · 模块 id=<moduleId>"`。
- `BasicComponent(title = "最近一次安装", bottomAction = { … })` —— 等宽字体日志区，160 dp 高、可滚动。
- 失败时额外 `WarningCard`。

串行控制：`builtinBusy: String?`（同时只允许一个安装）。apd 的 root-exec 本就串行，UI 也不该装作能并发。

线程模型：点击 → `Thread { … }.start()`，因为 `getOrCreateRootKey()`、`sha256`、`apd module install` 都是阻塞的。结果回到 Compose 状态用 `mutableStateOf` 赋值（Compose 会自己切回主线程重组）。

KDoc 里记了四条纪律：assets 是官方 release 原样 zip、A 步由 `check_builtin_assets.py` 守 sha256、Mountify 必须改 `config.sh`、一切经 `ApdClient.rootExec + busybox` 且 argv 数组不经 `sh -c`。

## 打包与门禁（三道）

### 1. `apk.yml` 随包断言

build 后的「Assert APK contains required AArch64 natives」步，asset 循环从 7 项扩到 9 项，新增两个 zip。漏包的话运行期 `assets.open()` 当场抛异常，用户只看到「安装失败」。

### 2. `check_apk_payload.py --builtin` 双向断言

- 正向：清单里每个组件的 zip 必须在 APK 里，且 sha256 与清单一致。
- 反向：APK 里 `assets/builtin/*.zip` 里不允许有清单外的文件（`builtin:unlisted`）。

反向这条是为了防「加了新 zip 忘了登记」—— 那种情况下正向全绿，用户看到一个装不了的 zip。

### 3. `check_builtin_assets.py` 三方一致（98 → 893 行）

这是最有价值的一道，因为它守的是**静默失效**。详见 [03-quality-gates.md](03-quality-gates.md)，这里只列结论：

| 断言族 | 抓什么 |
|---|---|
| `[field]` | 清单缺必填字段（13 项） |
| `[file]` `[size]` `[sha256]` | 磁盘文件与清单不符 |
| `[unlisted-asset]` | 磁盘有 zip 但清单没登记 |
| `[zip:module.prop]` | zip 里没有 module.prop |
| `[zip:module_id]` `[zip:version_code]` | 清单描述与 zip 内实际不符 |
| `[zip:customize.sh]` | zip 根目录没有 customize.sh |
| `[zip:inject_mount_device]` | 注入标记与 `config.sh` 实际内容**双向**不符 |
| `[kotlin:*]` | Kotlin 表与清单逐字段不符（含 `assetName`、`unlisted`） |

### 为什么需要 `[zip:*]` 和 `[kotlin:*]` 两组

前四条断言都拿 sha256 当锚。**sha256 只证明「zip 一字节没动」，不证明清单对它的描述是对的。** 把 `module_id` 手写成错值：zip 没动 → sha256 匹配 → 四条全绿 → 设置页把错的「模块 id」显示给用户，装的时候 apd 按真实 id 装，两边永远对不上。

`inject_mount_device` 漏标成 `false` 更危险：装完不注入 → overlay 挂载点设备名还是 `"overlay"` → Zygisk 侧按设备名 umount 找不到 → 「模块装了但没生效」，无任何报错。

`[kotlin:*]` 存在的理由：清单 `app/builtin-components.json` 在 `app/` 下、**不进 APK**，所以运行期读不到它；设置页实际渲染的是 Kotlin 硬编码的 `COMPONENTS` 表。两份数据源无人对账 = 改一边不改另一边，用户看到的来源/sha256 就是假的。

**这道门禁第一次在真实仓库上跑，当场报 6 个 problem** —— 漂移不是假想，是已发生的事实（`inject_mount_device` 两处缺失 + 两条 `notes` 文案不同）。

## 合规

`app/src/main/assets/NOTICE-APK.md`（59 → 91 行，七章）新增：

- **四、busybox（Magisk v31.1，GPL-2.0）** —— 记录来源 APK 的 sha256、`lib/arm64-v8a/libbusybox.so` 的 1,710,600 B / sha256、用途（所有模块脚本的唯一解释器 + App 注入用的 sed/cat）、GPL-2.0 全文未随包可于何处取得、元数据 `assets/busybox-meta.txt`。
- **五、内置模块组件（不随包修改内容）** —— 表格列出两个组件的 versionCode、文件路径、字节数、sha256、许可、上游 URL，并说明「未改源码；Mountify 只改**运行期副本**的一行配置值；zip 内原始文件不动」。

`quality/static/check_licenses.py` 会核 `LICENSES.md` 里每个上游文件的 sha256，但**不核 assets 里的 zip** —— 那部分由 `check_builtin_assets.py` 的 sha256 断言覆盖。
