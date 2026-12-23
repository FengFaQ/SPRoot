
## app/src/main/java/com/sproot/manager/MainActivity.kt

```text
/**
 * 唯一 Activity —— 照抄 KernelSU `MainActivity` 的 miuix 分支（去掉 Navigation3 外壳与
 * Material 分支后的最小骨架）：
 *  - 边到边 + 透明状态栏/导航栏，明暗图标随主题；
 *  - 内容由 [AppRoot] 负责（MiuixTheme + 4 页 HorizontalPager + 毛玻璃底栏）。
 *
 * KSU 的 splash / NavigationEvent / ViewModel 均未引入（本项目无对应业务）。
 */
// ① 首屏构建失败要落证据（CrashHandler 写 crash 报告）。这里不用 runCatching 吞掉：
//    吞掉 = 永久白屏。改为捕获后设一个兜底错误 UI（compose 组合异常在首帧渲染时抛出，
//    setContent 本身几乎不抛；真正会抛的是 setContent 内部 lambda 的首次组合，
//    它发生在 onContent 签名之外，因此这里再兜一层 Recomposer 外的 setText 兜底）。
// 边到边与系统栏明暗都由 [AppRoot] 处理 —— 那里能读到用户选的主题模式，
// 所以选「浅色/深色」时系统栏图标会跟着反过来，而不是一直跟着系统。
// 首屏组合失败：落证据 + 设兜底错误 UI（不让用户面对白屏无提示）。
// 兜底也失败（Activity 已异常）→ 重新抛出走系统崩溃流程（CrashHandler 已落报告）
// ② Android 8.0~9（minSdk 26 覆盖范围）导出产物到公共 Downloads 需要
//    WRITE_EXTERNAL_STORAGE 运行时授权（Android 10+ 走 MediaStore 无需）。
//    首启请求一次；用户拒绝后导出失败文案（EXPORT_FAILED）会引导去设置授权，
//    重新修补导出时本请求会再次弹出（BUG-APP-6）。
```

## app/src/main/java/com/sproot/manager/SPRootApp.kt

```text
// ① 崩溃兜底最先装：之后任何初始化异常都能落证据（后台线程只记录不闪退）
// 启动期清理 root-exec 临时密钥残留（ApdClient/DaemonBootstrap 的 finally 删除失败时
// 承诺"下次启动清理"——兑现它；正常删除成功的场景此目录为空，成本可忽略）。
// PATCHING 过期调和（BUG-APP-10）：修补中进程被杀 → 状态机永久卡"修补中"。
// 启动时 PATCHING 且超过 30 分钟未更新 → 降级 UNPATCHED（重新修补即可）。
// App 自引导（人类指令 A）：冷启动时确保 AP 守护在运行。
// 内部先 apd selftest 探测（stage=daemon_ready 即在跑），未部署视为正常初始态；
// 已部署但未运行 → 通过 root-exec 拉起 daemon。结果落 SharedPreferences，主页只读展示。
// ① 全捕获：任何异常都不得冒泡到线程默认处理器/主线程。
// 启动时仅在「未修补」状态主动请求 root / 自动配置；已修补状态由 init rc / 上次部署负责，
// 不在每次打开管理器时重复申请 root 权限。
```

## app/src/main/java/com/sproot/manager/core/ApdClient.kt

```text
/**
 * AP 二进制客户端 —— 管理器**唯一**的 root 提权入口（契约 v1.1 §8）。
 *
 * ## 职责边界（lead 裁决：收敛到 AP）
 * Kotlin 侧只做三件事：
 *  1. 把 **47 字符内核密钥**写入**私有目录**临时文件（0600），调用返回后立即删除；
 *  2. `apd root-exec --superkey-file <tmp> [--uid] [--scontext] [--timeout] -- <cmd...>` 起进程；
 *  3. **只看 exit code** 判成败（不解析人类文本），并把 stderr/stdout 原样落盘。
 *
 * 绝不做：execve 提权、JNI 提权、在 argv 或日志里出现密钥、`sh -c` 拼串。
 *
 * 退出码映射（§8.5）：
 *  - 0   成功
 *  - 1   一般失败 → 展示 stderr 摘要
 *  - 2   用法错误 → 视为 bug，展示原始 argv
 *  - 124 超时
 *  - 125 提权失败/未授权（静默）→ "密钥无效或需重新修补"，**不重试**
 *  - 126 命令不可执行 → 需重新部署
 *  - 127 命令不存在 → 需重新部署
 */
/** 部署目标（app 域不可 exec，只作为 root 的目标命令参数） */
/** 管理器侧串行化 root 操作（§8.1-4：AP 不保证并发安全） */
/** 给 UI 的稳定解释；未知码也原样带上，不吞。 */
/**
     * **引导器**（唯一可作为"被执行文件"的路径）：永远 `nativeLibraryDir/libapd.so`。
     *
     * SELinux 域约束（真机事故，人类 2026-11-10 指出）：`untrusted_app` 域只对
     * `nativeLibraryDir`（apk_data_file）有 execute 权限；`/data/adb/` 下的路径（adb_data_file/
     * apk_data_file 的其它标签）**不可由 app 域 exec**。若把 `/data/adb/apd` 当引导器 → 部署完成后
     * root-exec 全线 SELinux 拒绝（"部署前能用，部署后反而不能用"）。
     * 因此引导器固定为 nativeLibraryDir；部署目标只作为**参数**交给 root 去执行。
     */
/** 部署目标（daemon 真实路径）：只能作为 root-exec 的目标命令参数，不得由 app 域直接 exec。 */
/** 命令路径：部署后用 `/data/adb/apd`（由 root 执行），首装前用引导器副本。 */
// 可执行性按**引导器**判定（app 域只允许 exec nativeLibraryDir）
// 骨架阶段不阻断修补（修补本身是用户态纯文件操作）；部署完成后再置 true
/**
     * 唯一 root 调用入口。阻塞，必须在后台线程调用。
     *
     * @param context 用于解析未部署时的 APK 内副本与临时密钥文件目录
     * @param superKey 47 字符内核密钥（内核 ABI 47+NUL；App 原样写入临时文件，apd 读文件后与内核比对）
     * @param command 目标命令 argv（**已经是数组**，不做任何字符串拼接）
     * @param uid 可选 --uid
     * @param sContext 可选 --scontext
     * @param timeoutSec 可选 --timeout（AP 侧超时，管理器另有外层超时）
     */
// 引导器永远是 nativeLibraryDir/libapd.so（SELinux：app 域不得 exec /data/adb/*）
// 新 manager-UID 认证不需要为每次 root-exec 写临时凭据；仅首次 deploy 仍兼容旧 apd
// 的 --superkey-file 目录命名流程。省去高频命令的磁盘写/删与密钥材料处理。
// --superkey-file 是 apd 顶层参数（clap）：必须放在子命令 root-exec 之前，
// 否则 `apd root-exec --superkey-file ...` 会以 rc=2（unexpected argument）直接失败。
// argv 脱敏后再记录日志：密钥只在临时文件里，argv 中只有路径
// reader 线程写、主线程可能在 join(2000) 超时后读取：必须用线程安全缓冲，
// 否则后台子孙仍持有管道时会出现数据竞争/结果损坏。
// BUG-APP-8：截断到上限后必须 drain 到 EOF（读而不存）——
// 否则子进程写满 stdout 管道会阻塞在 write 上，被外层超时判成 124（假超时）。
// 契约要求：调用返回后立即删除临时密钥文件
/**
     * 首次部署 / 重新部署：引导器提权后执行**引导器自身**的 `deploy`。
     *
     * 自举链（人类 2026-11-10 要求校验）：
     * `libapd.so --superkey-file <keyfile> root-exec -- libapd.so deploy --source <nativeLib>`
     * —— 此时 `/data/adb/apd` 还不存在（或不应作为引导器），deploy 成功后写入 `/data/adb/apd`。
     */
/**
     * 卸载 AP：删除部署链（`apd undeploy [--keep-modules]`）。
     *
     * ## 为什么用引导器执行，而不是已部署的 `/data/adb/apd`
     * `apd/src/deploy.rs` 的 `undeploy()` 最后一步是删掉 `DAEMON_PATH`（= `/data/adb/apd`）
     * 本身。若拿它当执行体，就是「运行中的二进制 unlink 自己」——Linux 上可行（inode
     * 存活到退出），但一旦中途失败，剩下的就是半删状态。改用 `nativeLibraryDir/libapd.so`
     * 当执行体，`/data/adb/apd` 就只是纯删除目标，语义干净。
     *
     * ## 破坏性（KDoc 必须写清，UI 也必须二次确认）
     * 按 `undeploy()` 的实现顺序，它会删：`bin/su` 符号链接 → `/data/<key前16位>` 隐藏目录
     * → **`/data/adb/sproot/key`（唯一的内核密钥，删掉后旧修补镜像永久失配）** →
     * `/data/adb/sproot/` 整目录 → `bin/{busybox,resetprop,magiskpolicy}` 与模块脚本用的
     * `apd` 符号链接 → `[--keep-modules 不给时]` modules / modules_update / metamodule →
     * 工作目录 `/data/adb/ap/` → 最后 `/data/adb/apd`。
     *
     * 因此本方法**仅供用户显式确认后调用**，恢复唯一途径是重新修补 boot 镜像并刷入。
     *
     * @param keepModules 真（推荐 / UI 默认）：保留 `/data/adb/modules*` 与 metamodule 目录，
     *   即用户装过的模块数据不丢；假则连模块一起清空。
     */
/** 便捷：root-exec 包裹 `apd <subcommand...>`（命令路径部署后优先 /data/adb/apd，由 root 执行） */
/** APK 内置 apd 版本信息（assets/apd-version.txt，由 CI 从 artifact 一并打入） */
/** 设备上已部署 apd 的版本信息（`apd version --json`） */
/**
     * 版本一致性检查（sys-guard 契约要求）：
     * 内置 commit ≠ 已部署 commit 时**必须提示重新部署**，不允许静默用旧二进制跑 root-exec。
     * @return null 表示一致或无法判定（不阻断）；否则返回给人看的提示。
     */
/** 直接 exec（非 root；仅用于只读探测，如 version/selftest） */
// 直接 exec 由 app 域发起 → 只能用引导器（/data/adb/* 会被 SELinux 拒绝）
// BUG-APP-8：drain 到 EOF，超出 2000 行丢弃不存，避免管道满阻塞子进程（假超时）
/** 非 root 探测：`apd version --json`（§8.3，任意身份）；app 域直接 exec → 用引导器。 */
// 0600：仅本 uid 可读（AP 以同 uid 启动，可读）
```

## app/src/main/java/com/sproot/manager/core/ApdSelfTest.kt

```text
/**
 * AP 首启自检（`apd selftest --json`）的结果模型与缓存。
 *
 * 语义（契约 v1.1 + sys-guard 自检约定）：
 *  - `stage=undeployed` 时进程 **exit 0**（"AP 未部署" 是正常状态，不是错误）→ UI 显示"未部署"；
 *  - **exit 125（提权被内核静默拒绝）在首启时同样是正常初始态**：说明内核尚未刷入修补镜像，
 *    不是"自检失败"。文案必须是「尚未部署 AP 守护（需先刷入修补后的镜像）」，且不得标红；
 *  - 其它 stage（如 `deployed` / `daemon_ready` / `needs_repair`）按 stage 原样展示；
 *  - 失败（非 0 且非上述正常初始态）→ 显示"自检失败"并保留原始输出。
 *
 * 结果写入 SharedPreferences，供主页/设置页**只读展示**（避免每次进页面都起进程）。
 */
/**
     * 单条自检项（`apd selftest --json` 的 `checks[]` 元素）。
     *
     * `status` 是 apd 给的**四态**（见 `apd/src/selftest.rs` 顶部注释）：
     *  - `ok`      通过；
     *  - `fail`    未通过；
     *  - `unknown` 无法判定 —— **不是通过**（"could not be determined — not a pass"）；
     *  - `pending` 尚未适用（`stage=undeployed` 时），此时 `ok=true` 但要显示成"待部署"，
     *              不能画成绿色对勾，否则用户以为组件已经在工作。
     */
/**
         * `checks[]` 的原始 JSON 数组子串。
         *
         * 为什么不从 [raw] 里解析：`raw` 被截断到 4000 字符（含 stderr），而 apd 一次自检
         * 有 21 条检查项、detail 里带完整路径，装不下。这里单独留一份原文，
         * [checks] 再惰性解析，两处互不干扰。
         */
// 首启最常见：客户端有密钥但内核未刷补丁镜像 → apd root-exec 返回 125。
// 这是**正常初始态**，不能写成"密钥无效/失败"。
/** 正常初始态：AP 未部署（exit 0）或内核未刷补丁导致提权被拒（exit 125） */
/**
         * 解析后的检查项列表。
         *
         * 惰性：设置页只在展开「Zygisk 组件」时读它，且 [load] 从 SharedPreferences
         * 反序列化时不该付解析成本。[checksRaw] 为空（旧记录 / 非 JSON 输出）→ 空列表。
         */
/** 按名字取一条检查项，找不到返回 null（apd 版本不同会有增删，调用方必须容忍） */
/**
     * 执行自检（阻塞，调用方放后台线程）。
     * 有密钥时经 root-exec（完整能力）；无密钥/未部署时回退直接 exec（只读探测）。
     */
// escalation_failed（125）时把 KeyMatch 的精确诊断并入 summary：
// 用户看到的是"密钥不一致 → 重新修补刷入"而不是笼统的"密钥无效"。
// 契约：未部署是正常状态（exit 0），不是错误
/**
     * 从 `selftest --json` 输出里截出 `"checks": [ … ]` 的数组子串。
     *
     * 不能直接 `MiniJson.objectOf(stdout)["checks"]`：`parseFlatObject` 会**跳过嵌套**，
     * 见 `MiniJson.kt:172`（`if (rawValue.startsWith("{") || rawValue.startsWith("[")) return@forEach`）。
     * 所以先按括号配平手工切出来，再交给 `MiniJson.arrayOfObjects`。
     *
     * 找不到 `checks` 键（apd 版本旧了、或输出根本不是 JSON）→ 返回空串，UI 走"未提供检查项"分支。
     */
// 没配平（输出被截断）→ 宁可返回空，也不要把半截数组塞给解析器
// apd 用 serde 写布尔，MiniJson 的 parseFlatObject 只按标量取 → 得到的是 "true"/"false"
```

## app/src/main/java/com/sproot/manager/core/AppLog.kt

```text
/**
 * 全局日志。
 *
 * 关键点（对应旧版缺陷 ⑤）：日志**先落盘再生效**——每条日志同步追加到
 * `filesDir/logs/session-<ts>.log` 并 flush，即使进程被杀、UI 被卸载，
 * 用户也能在"设置 → 打开日志目录"里找到完整记录。
 *
 * 截图/复读能力由 UI 层提供，本类只保证「不丢一行」。
 */
/** Compose 可观察列表；整体替换以保证跨线程写入的可见性。 */
// 多行消息逐行缩进写入，保证文件可被 grep
/** 当前会话日志文本（用于复制到剪贴板/分享） */
```

## app/src/main/java/com/sproot/manager/core/AuthModels.kt

```text
/**
 * Root 授权模型（D：授权管理页）。
 *
 * ## 权威契约（apd commit d6c9ecb，apd-dev 已落地）
 * - 列表：`apd auth list --json` → **裸数组**，每项字段
 *   `{uid, package, label, app_icon_path, state, last_grant_at, last_deny_at,
 *     request_count, to_uid, sctx, exclude}`
 *   - `label`/`app_icon_path` 恒为 `null`（apd 侧无 PackageManager）→ **App 侧按 package 解析**
 *   - `last_grant_at`/`last_deny_at` 为 **unix 秒**
 * - 设置：`apd auth set --uid <uid> --state allow|deny --json` →
 *   `{ok, uid, state, previous, package, changed}`
 * - 撤销：`apd auth revoke --uid <uid> --json` → 同结构
 * - 日志：`apd auth log --json --limit N` → 裸数组（最新在前），每项
 *   `{ts, iso, uid, package, event, state, decision, previous, cmd_name, cmd_args, cmd_sha256, detail}`
 *
 * ## 严格白名单语义（对齐 KernelSU / APatch）
 * - `allow`：允许提权；
 * - `deny` / 没有记录：静默拒绝，不弹窗、不自动询问、绝不隐式放行。
 * - 只有用户在授权管理中手动把应用设为「允许」，该应用才进入白名单。
 *   管理器自身通过 Keystore 密钥 + root-exec 工作，不依赖本表。
 * - 旧版本落盘的 `ask` 在 apd 侧迁移为 `deny`；管理器遇到历史 `ask` 也按拒绝显示。
 *
 * ## 默认态
 * 默认授权态是拒绝：新应用不会因为安装、运行或请求 root 而获得任何权限。
 */
/** 客户端展示态：apd auth list 里没有该应用 → 未授权（默认态）；不对应任何 wire 值。 */
/** 宽容解析：缺失/空 → [NONE]；历史 `ask` 与任何未知非空值 → [DENY]（最保守）。 */
/** 单个被管理的应用（uid + 包名 + 当前授权态 + 统计 + App 侧解析出的名称/图标）。 */
/**
     * PackageManager 的 `firstInstallTime` / `lastUpdateTime`（unix 毫秒）。
     *
     * apd 只维护授权表，不感知应用安装时间；这两个字段由管理器在枚举已安装应用时补齐。
     * 仅存在于 apd 授权表、PackageManager 已枚举不到的历史 uid 保持 0L。
     * 用于复刻 KSU 授权页的「安装时间 / 更新时间」排序与「最近安装」默认搜索页。
     */
/** unix 毫秒（apd 给的是秒，Repository 已换算） */
/** App 侧 PackageManager 解析的应用图标；解析不到（包不存在）为 null → UI 用通用图标 */
/** 审计日志条目（apd 只给脱敏信息：无完整命令、无密钥；UI 不补全不猜测）。 */
/** unix 毫秒 */
/** request | set_state | revoke | grant | migrate */
/** allow | deny | ask（历史日志）| null */
/** allow | deny | ask_pending | null */
/** 授权操作（set/revoke）的返回；[supported] 区分"契约不匹配/未接入"与"业务失败"。 */
```

## app/src/main/java/com/sproot/manager/core/AuthRepository.kt

```text
/**
 * Root 授权数据层 —— D（授权管理页）的唯一数据入口。
 *
 * 契约来源：apd commit d6c9ecb（apd-dev，`apd auth list/set/revoke/log --json`）。
 * 全部命令 **root-only**，统一经 [ApdClient.rootExec]（契约 v1.1 §8 唯一特权入口）；
 * App 不直接读 /data/adb、不 execve 提权。
 *
 * ## 字段解析要点
 * - `label` / `app_icon_path` 恒为 `null`（apd 侧无 PackageManager）→ 本类用 App 的
 *   PackageManager 按 `package` 解析应用名与图标；包不存在（uid 无对应包）时
 *   label = `uid=xxxxx` + 通用图标（icon=null），**不崩、不显示空白**；
 * - `last_grant_at` / `last_deny_at` / `ts` 为 **unix 秒** → 统一换算成毫秒；
 * - 严格白名单：只有 `allow` 放行；`deny`/无记录/历史 `ask` 一律拒绝，无交互弹窗；
 * - 日志只有脱敏信息（无完整命令/无密钥），本类不补全、不猜测。
 */
/** 白名单默认说明（页面顶部展示；避免用户困惑"为什么新 App 申请不到 root"）。 */
// ------------------------------------------------------------------ 列表
/** 统一列表：**手机上所有已安装用户应用**（主数据源）+ apd auth list 的授权态合并。 */
/** apd auth list 是否读取成功；失败时列表仍展示（全部未授权）+ 提示 */
/**
     * 主数据源 = PackageManager 枚举的所有**用户应用**（人类指令 D：列出所有用户软件、默认未授权）；
 * 授权态来自 `apd auth list --json`，**只按 uid** 合并；不在列表里的应用 = [AuthState.NONE]。
 * 未按 uid 匹配上的 apd 行全部进入 extras，确保旧 uid/重装残留的授权可见且可撤销。
     *
     * [includeSystemApps] = true 时连系统应用一起枚举 —— 复刻 KSU `SuperUserViewModel.showSystemApps`
     * （默认隐藏，用户可在「更多」菜单里打开）。一个正常手机有 200+ 系统应用，默认全列会让列表
     * 彻底失去可用性；但**已授权 / 有 exclude 标记的系统应用必须始终可见**，否则用户无法撤销授权
     * （KSU `filterApps()` 同样对 `allowSu || hasCustomProfile` 无条件放行）。
     *
     * 阻塞，调用方放后台线程（枚举 + 图标解析 + root-exec）。
     */
// 只按 uid 合并：apd 的 authorize(SO_PEERCRED uid) 只认 uid。用包名兜底会把
// 「重装后新 uid 尚未刷新、旧 uid 仍 ALLOW」误显示成新 uid 已授权（实际被拒），
// 同时让旧 uid 的真实授权行被隐藏、无法撤销。
// apd 里有、但 PM 枚举不到（已卸载/无包名 uid）→ 追加，避免"幽灵授权"不可见
// 任何未按 uid 匹配上的 apd 行（旧 uid/已卸载/无包名）都必须保留可见、可撤销。
/**
     * 枚举已安装应用，默认状态 [AuthState.NONE]。
     *
     * @param includeSystemApps false（默认）只返回**用户应用**（排除 `FLAG_SYSTEM`，保留
     *   `FLAG_UPDATED_SYSTEM_APP` —— 后者是用户从商店更新过的系统应用，用户视角里就是普通应用）；
     *   true 时连纯系统应用一起返回。
     *
     * 注意：被这里过滤掉的系统应用，只要 apd 里有授权记录，[unifiedList] 的 `extras` 分支仍会把它
     * 补回列表 —— 所以「已授权但隐藏系统应用」不会出现「授权了却看不到、撤不掉」的死角。
     */
// firstInstallTime / lastUpdateTime 属于 PackageInfo（不是 ApplicationInfo）。
/** 列表（阻塞，调用方放后台线程）。 */
/** 用 PackageManager 解析应用名/图标；uid 无对应包时回落 `uid=xxxxx`（不崩、不空白）。 */
// ------------------------------------------------------------------ 写操作
/** 设置授权态：只允许 allow / deny；历史 ask 值一律按拒绝处理。 */
/** 撤销授权（等价置为拒绝）。 */
/**
     * 设置「排除模块影响」标记（apd `auth set --uid N --exclude true|false`）。
     *
     * 与三态授权是两个独立维度：`exclude=1` 表示该 uid 不挂载任何模块（等价 Zygisk 的
     * exclude 语义），授权状态不变。apd 的 `--exclude` 是 `num_args=0..=1` 的可选值，
     * 必须显式写成 `--exclude true` / `--exclude false`，裸 `--exclude` 只能表示 true，
     * 清不了标记，所以这里两种情况都带值。
     */
// ------------------------------------------------------------------ 日志
/** 审计日志（最新在前；apd 只给脱敏信息）。 */
// ------------------------------------------------------------------ 工具
/** 退出码 → 人话（125 = 当前密钥被内核拒绝：KeyMatch 给精确诊断，不笼统标失败）。 */
// KeyMatch 异常时回退通用文案——诊断器挂掉不能丢 125 本身。
/** `"null"` / 空白 → null。 */
/**
     * 解析 JSON **裸数组 of objects**（apd auth list/log 的返回形态）。
     * 复用 [MiniJson.objectOf] 解析每个扁平对象；嵌套对象/数组字段按契约不存在。
     */
```

## app/src/main/java/com/sproot/manager/core/BootReceiver.kt

```text
/**
 * 开机自引导（人类指令 A）：收到 `BOOT_COMPLETED` 时确保 AP 守护在运行。
 *
 * 与冷启动同一入口 [DaemonBootstrap.ensure]（幂等，先探测后拉起）。
 * 用 `goAsync()` 把工作放到后台线程，避免超过广播主线程时限。
 *
 * ## 硬预算（8s）
 * goAsync 的广播时限约 10s。DaemonBootstrap.ensure 单次探测最坏 ~20s
 * （rootExec 外层超时 = selftest timeoutSec 5 + margin 15），6 次轮询最坏 ~2 分钟——
 * 直接调 ensure 会把 receiver 拖过时限（系统判 ANR / 冻结进程）。
 * 因此这里用墙钟预算：8s 内没跑完就放弃本次（结果记 FAILED，
 * 下次开机/冷启动自动重试），并在 finally 里立刻 pending.finish()。
 */
/** 广播路径的墙钟预算（< goAsync ~10s 时限，留 2s 给 finish() 与进程收尾） */
// ① 全捕获：onReceive 里任何异常都不能抛（会 ANR/崩溃）；耗时工作一律 goAsync + 后台线程
// ② 硬预算：8s 内 ensure 没跑完就先 finish 广播（超时限会被判 ANR）；
//    工作线程随后自然结束（daemon 线程，不阻塞进程退出），结果由下次启动重试覆盖。
```

## app/src/main/java/com/sproot/manager/core/BuiltinComponents.kt

```text
/**
 * 内置模块组件（B 步）：把随 APK 分发的官方 release zip 装成 apd 模块。
 *
 * ## 为什么组件表硬编码，而不读 `app/builtin-components.json`
 * 那份清单在仓库的 `app/` 目录下，**不在 `src/main/assets/` 里，不进 APK**
 * （`app/build.gradle.kts` 未做任何 assets sourceSets 定制）。运行时读不到它，
 * 所以这里保留一份与清单逐字一致的表；两边的漂移由
 * `quality/static/check_builtin_assets.py`（校验 assets 文件 sha256/size）
 * 与 `tools/check.py` 的 Kotlin 静态自检兜住。改这里必须同步改那份 JSON。
 *
 * ## 为什么要在装完之后再改 Mountify 的 config.sh
 * Mountify 的 `customize.sh` 在安装末尾会把 `config.sh` 复制到持久目录
 * `/data/adb/mountify/config.sh`（**只在文件缺失或旧版 <166 时复制**），此后
 * `post-fs-data.sh` 只 source 持久副本、不再读模块目录里那份。而 zip 里那份
 * 是 `MOUNT_DEVICE_NAME="overlay"`，必须改成 `"APatch"` 才能让 Zygisk 助手
 * 认出并卸载 SPRoot 的挂载点（zip 内注释原文：「you can put "KSU", "APatch"
 * here so a zygisk provider can umount」）。安装后覆盖持久副本是**幂等**的：
 * 重装时 `customize.sh` 发现文件已存在就不再覆盖。
 *
 * ## 为什么注入走 `busybox sed -i` 而不是 `sh -c`
 * 本项目铁律：`ApdClient` 与 `PatchPipeline` 都禁止 `sh -c` 拼串（见
 * `core/ApdClient.kt:17`、`core/PatchPipeline.kt:38` 的 KDoc）。`rootExec` 的
 * argv 是数组，直接调 `busybox sed -i <expr> <file>` 只传参数、不经 shell，
 * 既守住铁律又能拿到逐个参数的日志。`busybox` 里确有 `sed` applet（实测
 * Magisk v31.1 的 aarch64 busybox 含 sed/cat/grep/setfattr）。
 */
/** assets 下的目录名（`app/src/main/assets/builtin/`） */
/** Mountify 持久配置里控制挂载设备名的键 */
/** 让 Zygisk 助手能认出并卸载 SPRoot 挂载点所需的取值 */
/** apd 部署时装好的 busybox（`defs::BINARY_DIR` + `busybox`） */
/** Mountify 的持久配置副本（运行时只读这一份） */
/**
     * 一个内置组件。[size] 与 [sha256] 必须与官方 release 逐字一致，也必须在
     * `app/builtin-components.json` 里同样登记；复制到 cache 后会逐步校验。
     */
/** 装完后是否需要注入 `MOUNT_DEVICE_NAME`（只有 Mountify 需要） */
/** 注入结果：`verified` 只有在回读到的行逐字等于目标值时才为 true */
/** 一次安装的完整结果（交给 UI 直接展示，不做二次解读） */
/** 人类可读的步骤流水，UI 原样显示，便于用户/开发者定位失败环节 */
/**
     * 把 assets 里的 zip 复制到 cache 并逐项校验。
     *
     * 校验顺序刻意从便宜到贵：先 `ModuleRepository.validateZip`（PK 头/大小上限），
     * 再比 size，最后算 sha256。任何一步失败都会删掉半成品，不把坏包留给 apd。
     *
     * @return (文件, null) 成功；(null, 原因) 失败
     */
/**
     * 安装一个内置组件（**必须在后台线程调用**：内部会起 apd 子进程，
     * `ModuleRepository.install` 的单次超时是 300 s）。
     *
     * 步骤：assets → cache（校验）→ `apd module install` →（Mountify）注入并回读。
     */
// 失败保留缓存包，方便用户重试时看清原因（同 ModulesPage.installFromUri 的取舍）
/**
     * 把 `/data/adb/mountify/config.sh` 里的 `MOUNT_DEVICE_NAME` 改成 `"APatch"`，
     * **并回读确认**（ARCHIVE §6 的 B 步明确要求「注入并回读验证」）。
     *
     * 全部通过 `rootExec` 调 busybox 完成，argv 数组、不经 shell：
     * `busybox sed -i 's|^MOUNT_DEVICE_NAME=.*$|MOUNT_DEVICE_NAME="APatch"|' <file>`，
     * 随后 `busybox cat <file>` 读回。
     */
```

## app/src/main/java/com/sproot/manager/core/Capabilities.kt

```text
/**
 * 入口能力自检（缺陷 ①：每次修补前必须跑，绝不"先跑了再说"）。
 *
 * 设计要点：
 *  - 每条检查都要给出 **可读的 detail**（含绝对路径、实际值），失败时直接展示给用户；
 *  - blocking=true 的条目只要一条不通过就**不进入修补**，而不是让引擎/进程在后面莫名其妙失败；
 *  - 结果同时写入日志，便于事后复盘。
 */
/** 最小可用存储要求（覆盖 boot.img + 解包 + 修补产物，留 2 倍余量） */
// 1. ABI
// 2. 修补引擎
// 3. magiskboot
// 4. 存储空间
// 5. Root 密钥可用（写入真实记录，确保 release 也能取到）
// 6. 输入镜像（若已选择）
```

## app/src/main/java/com/sproot/manager/core/CrashHandler.kt

```text
/**
 * 全局崩溃兜底（人类真机反馈 ①，2026-11-10）。
 *
 * 目的：**下次崩了能自己拿到证据**，不用等人类抓 logcat。
 * - 任何未捕获异常：写 `crash-<时间>.txt`（机型/版本/线程/完整堆栈/最近 200 行 AppLog），
 *   并尽力复制一份到 `Downloads/SPRoot/`；私有目录 `filesDir/crash/` 保底。
 * - **后台线程**的未捕获异常只记录、不闪退（能降级就降级；初始化路径都在后台线程）；
 *   主线程异常写证据后交回系统默认处理（主线程栈已坏，继续跑不安全）。
 * - 本对象自身全程 runCatching，绝不在崩溃处理里再抛异常。
 */
// 后台线程：记录后吞掉，避免"首次初始化异常 → 整个 App 闪退"
/** 已保存的崩溃报告（设置页可导出/查看用；最新在前）。 */
// 尽力导出到公共 Downloads/SPRoot（MediaStore 失败则仅保留私有目录）
```

## app/src/main/java/com/sproot/manager/core/DaemonBootstrap.kt

```text
/**
 * App 自引导启动 AP 守护（人类指令 A，2026-11-10）。
 *
 * ## 为什么不需要 init_boot 自启注入
 * SP 的提权**不依赖 daemon**（内核直接比对密钥）；但 daemon 负责模块 service 阶段、
 * uid-listener、授权 socket、userspace boot-completed —— 需要有人把它拉起来。
 * SK 引擎没有 `call_usermodehelper` 之类的启动器，旧方案靠 init_boot ramdisk 的 rc
 * 拉起 daemon，属于绕路（APatch/SK 都不需要改 init_boot）。
 *
 * 因此改为：**App 自己通过 root-exec 提权把 daemon 拉起来**：
 * ```
 * App 冷启动 / 收到 BOOT_COMPLETED
 *   → apd selftest --json 探测（stage=daemon_ready 即在跑）
 *   → 不在跑且已部署 → apd root-exec -- /data/adb/apd --superkey-file /data/adb/sproot/key daemon
 *     （daemon 是常驻进程，root-exec 父进程不等待 → 启动确认后销毁父进程，daemon 留在后台）
 * ```
 *
 * 幂等：daemon 自身有 flock 单实例锁；App 侧也先探测，已在跑就不重复启动。
 * 失败必须可见：结果落 SharedPreferences，主页读取后以错误卡显示原因（不静默）。
 * init_boot 注入代码保留为**高级选项**，不再是自启的必要条件。
 */
/** 两次自动尝试的最小间隔（冷启动 + 切回前台可能连续触发） */
/** 最近一次结果（主页只读展示；无记录返回 null）。 */
/**
     * 幂等确保 AP 守护在运行（**阻塞**，调用方放后台线程）。
     *
     * @param source 触发来源（cold_start / boot_completed / manual），仅用于日志
     */
/** 探测/拉起用的 root-exec 超时（只是问一句"daemon 在跑吗"，绝不等 60s） */
/**
     * 带预算的幂等自引导。
     *
     * @param startAttempts 拉起后的确认轮询次数（每轮 sleep(400) + 一次 5s 超时探测）。
     *   冷启动路径（无时限约束）用默认 6 次（最坏 ~2 分钟）；
     *   BOOT_COMPLETED 广播路径必须用 2 次——goAsync 时限约 10s，
     *   否则 receiver 超时被系统冻结，pending.finish() 迟迟不执行（ANR 记录）。
     */
// 人类真机反馈：冷启动路径绝不能有同步 root-exec（慢设备会 ANR/被杀 → "首次打开闪退"）。
// 调用方已在后台线程；这里再兜一层，误用直接返回失败而不是阻塞主线程。
// 刚确认过在跑 → 不重复探测（省掉一次 apd 进程）
// ① 探测：apd selftest 的 stage 权威判定（daemon_ready = 在跑）
// 首次探测：5s 超时（仅探测 daemon 是否在跑；真正执行用户命令时才用长超时）
// 自动配置：首次使用/部署物缺失时由管理器自行完成部署，用户无需在设置页操作。
// 125 = 当前密钥被内核拒绝：给 KeyMatch 的精确诊断（密钥不一致 → 重新修补刷入），
// 不再笼统标 NOT_DEPLOYED。NOT_DEPLOYED 态不标红（isNormalInitial），错误态更诚实。
// ② 已部署才拉起（/data/adb/apd 是 deploy 产物）
// ③ 拉起：daemon 常驻，root-exec 父进程不等待 → 确认后销毁父进程（daemon 在独立进程组存活）
// 引导器：app 域只能 exec nativeLibraryDir；/data/adb/apd 仅作为 root 的目标命令
// root 侧硬超时：普通 app 无法 kill 已提权子进程，必须由 root-exec 自己兜底。
// --detach：root 侧 fork 新 session，最多等 10s 就绪；超时由 root 杀整个
// 新 session 并回收，不会留下持 daemon.lock 的半启动进程。
// 不用 Redirect.DISCARD（API 级别不保证可用）：丢弃输出到 /dev/null
// 轮询确认（次数由 startAttempts 决定；--detach 已由 root 侧完成有界启动与清理）
// daemon 在独立进程组：销毁 root-exec 父进程不影响 daemon
/** daemon 就绪 = 设备运行在修补后的内核 → 安装状态置 ACTIVE（主页「已安装」的唯一来源）。 */
/** 0600 临时密钥文件（与 ApdClient.rootExec 同一 ABI：47 字符明文）。 */
```

## app/src/main/java/com/sproot/manager/core/DirectInstaller.kt

```text
/** KSU 式「直接安装」：仅当管理器已具备 root 时显示；把已验证产物写入当前 boot 分区。 */
/** 探测 root 是否可用（仅 UI 决定是否显示入口）。 */
/** 把修补产物 dd 到真实 boot 分区；只接受本次管线留在应用 cache 的已验证产物。 */
// 用 root 侧 busybox test 探测：app 域常因 SELinux 看不到 /dev/block 节点。
```

## app/src/main/java/com/sproot/manager/core/Elf.kt

```text
/**
 * ELF / 压缩格式探测。
 *
 * 全部走「读文件头字节」的静态判断，不 exec、不依赖 file(1)。
 * 用途：①入口能力自检（引擎与 magiskboot 是否 AArch64 ELF）②内核是否仍被压缩。
 */
/** AVB footer 固定长度（64 B，位于镜像最后 64 字节） */
/** AArch64 的 ELF e_machine 值 */
// e_machine 位于 offset 18，小端 16 位
/** @return 压缩格式名（gzip/lz4/zstd/xz/bzip2/lzop），未压缩返回 null */
/** Android boot image 魔数（boot_img_hdr_v0：offset 0 处 8 字节 "ANDROID!"） */
/**
     * 检测 AVB footer（boot.img 尾部 64 字节结构，magic "AVBf"）。
     * 用途：重打包后确认 AVB footer 仍保留（不触碰 AVB 密码学，但需要它还在原位）。
     */
/**
     * AVB footer 结构（Android AVB 定长 64 B，位于镜像最后 64 字节）。
     *
     * 注意：AVB 的整数字段全部是**大端（big-endian）**（avbtool 用
     * `be32toh`/`be64toh` 序列化，见 avb_footer 校验函数）：
     * ```
     * offset  0  magic[4] = "AVBf"
     * offset  4  version_major       (u32, BE)
     * offset  8  version_minor       (u32, BE)
     * offset 12  original_image_size (u64, BE)
     * offset 20  vbmeta_offset       (u64, BE)
     * offset 28  vbmeta_size         (u64, BE)
     * offset 36  reserved[28]
     * ```
     * **vbmeta_offset 是分区镜像内的绝对偏移**（不是「距文件尾的距离」）：
     * avbtool 的 `extract_vbmeta_image()` 直接 `image.seek(footer.vbmeta_offset)`，
     * `resize_image()` 也以 `vbmeta_offset + vbmeta_size` 作为 vbmeta 末端，footer 永远在
     * 最后一个 block。实测魅族 21 boot.img：`vbmeta_offset=33,898,496`、`vbmeta_size=2,496`、
     * 文件长 100,663,296 → vbmeta 实际就在 33,898,496（紧接原始镜像尾部），
     * 其后是分区零填充，最后一 64 B 才是 footer。因此内嵌 vbmeta 区段 =
     * `[vbmeta_offset, vbmeta_offset + vbmeta_size)`。
     */
/** 分区尾部原始 64 字节（含 reserved）；AVB 不变量要求产物逐字节保留。 */
/** 字段非法原因（null = 可定位）；AVB-3 降级 WARN 时必须写明原因，不得静默跳过。 */
/** vbmeta 区段在分区镜像内的绝对起点；非法时返回 null（原因见 [vbmetaProblem]） */
/**
     * 比对两个文件中同一区段是否逐字节相同。
     * @return null = 相同；否则返回**首个差异的文件绝对偏移**
     */
```

## app/src/main/java/com/sproot/manager/core/Exporter.kt

```text
/**
 * 产物导出：写到用户可访问的 Downloads/SPRoot/。
 *
 * 为什么不用 getExternalFilesDir：刷入需要用户 / PC 能找到文件；
 * app 私有外部目录在 Android 11+ 只能通过 SAF 访问，PC fastboot 场景取不到。
 *
 * Android 10+ 走 MediaStore（无需存储权限）；Android 9 及以下回退到公共 Downloads 目录
 * （需要 WRITE_EXTERNAL_STORAGE，manifest 中已按 maxSdkVersion=28 声明）。
 */
/**
     * Android 9 及以下写公共 Downloads 需要运行时 WRITE_EXTERNAL_STORAGE
     * （Android 10+ 走 MediaStore 无需）。调用方（Pipeline/PatchPage）导出失败时
     * 用它区分"缺权限"与其它 IO 失败，给出可操作的文案（EXPORT-2）。
     */
/** 删除一次已导出的产物（双产物"一半成功"回滚用；MediaStore 与 legacy 双路径）。 */
```

## app/src/main/java/com/sproot/manager/core/InstallState.kt

```text
/**
 * 安装/修补状态机（借鉴 APatch 的 10 态双轴思路，简化为单轴 7 态）。
 *
 * ```
 * 未修补 ──修补成功──> 已修补·待刷入 ──daemon 探测就绪──> 已激活
 *    ├──修补失败──> 错误 ──重试成功──> 已修补·待刷入
 *    └──导出失败──> 导出失败（产物已生成，可重新修补导出）
 * ```
 *
 * 为什么需要它（旧版缺陷）：旧管理器没有"待刷入"这类中间态，
 * 用户无法区分"产物生成了"和"已经刷进设备"，容易被"成功"文案误导。
 *
 * ## 实际状态转移（与代码一致，2026-11-13 修订）
 *  - ACTIVE 由 [DaemonBootstrap] 真实探测（apd selftest stage=daemon_ready）跳转：
 *    [markActiveDetected] 是 ACTIVE 的唯一来源（授权成功 ≠ 已安装）。
 *  - PATCHED_PENDING_FLASH / FLASHED_PENDING_REBOOT 仍保留为持久化记录
 *    （markPatchedPendingFlash 写前者；后者作为已刷入待重启的持久化标记保留），
 *    但**不再有手动确认按钮**（v2 UI 精简后删除了旧 PatchPage 的两级状态卡）。
 *  - EXPORT_FAILED（本机新增）：修补/校验全部通过、仅写 Downloads 失败——
 *    产物完好、可重试导出，与"修补本身失败"的 ERROR 语义区分。
 */
/** 修补/校验全部通过，仅写 Downloads 失败：产物完好，可重试导出（≠ 修补失败） */
/** 单个产物（P2 双镜像：boot 与 init_boot 各一条） */
/** 本次修补的全部产物（boot / init_boot）；旧数据为空表示只有 artifactDisplayPath 一个 */
/**
         * 修补所用密钥的指纹（SecretStore.fingerprintOf = sha256(key[0:16]) hex）。
         * 语义：**刷入镜像内嵌的密钥**（A）。KeyMatch 用它与当前 App 密钥（B）、
         * 已部署 key 文件（C）对账，root-exec 125 时给出精确诊断。
         * markPatching 时提前写入（防空窗），markPatchedPendingFlash 时确认刷新。
         */
// 裁决①：修补开始时就记当前密钥指纹——防空窗（修补耗时约 10s，
// 期间清数据概率低但零成本防御）。修补成功时 markPatchedPendingFlash 会再确认。
/**
     * @param audit 审计摘要（AVB 断言结论 / rc 注入结果），写入持久化 note 供 qa 从他处断言；
     *              为空时只写「导出成功，等待刷入」。
     */
/**
     * 真实探测到 AP 守护就绪（`apd selftest` stage=daemon_ready / 自引导成功）→
     * 设备确实运行在修补后的内核上。这是主页「已安装」的**唯一可靠来源**
     * （人类 2026-11-10：授权成功 ≠ 已安装；PATCHED_PENDING_FLASH/FLASHED_PENDING_REBOOT 都不算）。
     */
/** 导出失败（修补/校验已通过、仅写 Downloads 失败）：产物完好，可重试导出。 */
/**
     * PATCHING 过期调和（BUG-APP-10）：修补中进程被杀后状态机永久卡"修补中"
     * （无实时进程可对账）。App 启动时调用：PATCHING 且 updatedAt 距今超过 30 分钟
     * → 降级 UNPATCHED（重新修补即可，无部分产物需要提示）。
     * @return true = 发生了降级（调用方可记日志）
     */
```

## app/src/main/java/com/sproot/manager/core/KeyMatch.kt

```text
/**
 * 密钥与镜像匹配校验（真机 125 根因诊断，2026-11-13）。
 *
 * ## 三方指纹（口径统一 = sha256(key[0:16]) lowercase hex，见 SecretStore.fingerprintOf）
 * - **A 修补时密钥**：InstallState.keyFingerprint —— 刷入镜像内嵌的密钥；
 * - **B 当前 App 密钥**：SecretStore 实时计算 —— root-exec 提权时实际用的密钥；
 * - **C 已部署 key 文件**：apd `version --json` 的 `key_prefix_sha256`
 *   （apd/src/cli.rs print_version，任意身份可读）—— /data/adb/sproot/key（deploy 时写入）。
 *
 * ## 诊断矩阵（root-exec 125 时）
 * - B≠A（有 A 记录）→ [Verdict.APP_KEY_CHANGED]：密钥被重置（重装/清数据/轮换/48→47 迁移）
 *   → 重新修补+刷入即可恢复。
 * - B==A 仍 125 → [Verdict.MATCH_BUT_REJECTED]：App 密钥与修补记录一致 → 镜像可能没刷对，
 *   核对产物 sha256；多次失败报日志（可能是内核 hook 路径问题，需进一步定位）。
 * - 无 A 记录 → [Verdict.NO_RECORD]：无法精确诊断（渐进语义，见下）→ 给通用排查步骤。
 * - B≠C → [Verdict.DEPLOYED_KEY_STALE]：deploy 后 App 又换过钥 → 重新部署 AP。
 *
 * ## 渐进语义（物理边界，lead 裁决④确认）
 * A 与 B 同样随卸载/清数据消失——重装后 App 无从知道旧指纹，NO_RECORD 无法避免。
 * 精确诊断从"修补成功之后又发生换钥"的复现场景起生效；NO_RECORD 文案必须诚实：
 * 给通用排查步骤（核对 sha256 / 重刷 / 报日志），不承诺第一次就能精确诊断。
 */
/** A==B：当前密钥就是修补时的密钥（若仍 125 → 查镜像刷写，不是查密钥） */
/** A 存在但 ≠B：密钥被重置（重装/清数据/轮换/迁移）→ 重新修补+刷入 */
/** 无 A 记录：无法精确诊断 → 通用排查步骤 */
/** B≠C：已部署 key 文件与当前 App 密钥不一致 → 重新部署 AP */
/** 当前 App 密钥指纹（B）；密钥不可用时 null */
/** 修补记录里的密钥指纹（A）；无记录时 null */
/**
     * 已部署 key 文件指纹（C）：解析 `apd version --json` 的 key_prefix_sha256。
     * version --json 契约任意身份可读（app 域直接 exec 引导器）；读不到（未部署/
     * 进程失败/key 文件不存在时字段为 null）返回 null。
     */
/** A vs B 对账（125 诊断的主判定）。 */
/**
     * root-exec 125 的精确解释（5 个 125 出口统一文案）。
     *
     * 文案铁律（用户体验优先）：必须让用户知道**下一步做什么**，不留抽象错误码。
     * B==A 分支按 lead 补充 B 加"多次重刷仍失败请导出日志反馈"——该分支下可能是
     * 内核 hook 路径问题（patch_do_execve 符号选择），不能让用户死循环重刷。
     */
```

## app/src/main/java/com/sproot/manager/core/MagiskBoot.kt

```text
/**
 * magiskboot 执行封装（boot.img 解包/重打包、内核解压/回压）。
 *
 * 安全与可靠性约束：
 *  - 二进制以 `libmagiskboot.so` 随 APK 分发，位于 **nativeLibraryDir**，
 *    天然可执行、不受 filesDir noexec / SELinux W^X 限制（旧版在 filesDir 里 exec 是缺陷 ⑨）。
 *  - 调用走 `ProcessBuilder(cmd = [二进制, arg1, arg2...])`，**不经 sh -c、不拼字符串**（缺陷 ⑩），
 *    因此不存在注入与"引号被吃掉"的问题。
 *  - stdout+stderr 合并后**逐行实时**回调并落盘；进程超时被强杀时明确报告 timeout，
 *    绝不把"部分输出"当成功。
 */
/**
     * 执行 magiskboot 子命令（阻塞）。
     * @param onLine 每抓到一行输出回调（调用方负责落盘）；也可从 [ExecResult.lines] 拿全量。
     */
```

## app/src/main/java/com/sproot/manager/core/MiniJson.kt

```text
/**
 * 极简 JSON 取值器。
 *
 * 为什么不引 kotlinx.serialization：修补引擎的 NDJSON 事件流是**契约固定**的扁平对象
 * （见 SPROOT-DOC-C1 §2.3），一个 100 行的手写解析器就够；少一个编译插件 = CI 少一类失败。
 * 解析失败一律返回 null，由调用方记录"原始行"原文，绝不静默丢弃。
 */
/** 找不到 key 返回 null；找到返回 value 起始下标前的冒号位置探测点 */
// 必须是对象键：前面跳过空白后应为 '{' 或 ','
/**
     * 解析「对象数组」为 Map 列表（本项目够用的最小实现）。
     *
     * 用于 `apd module list --json` 与 `apd selftest --json`：
     * - 支持 `[{...},{...}]`；
     * - 每个对象只取字符串/数字/布尔标量字段（嵌套对象忽略，不报错）；
     * - 解析失败返回空列表，由调用方把**原始输出**完整展示（绝不静默丢数据）。
     */
/** 解析单个扁平对象（也用于 `apd selftest --json` 这类顶层对象） */
// ⚠️ 必须原样保留反斜杠：这里产出的 pair 会被 parseFlatObject 的
// readString 再解一遍转义；把 '\\' 剥掉会让 \" 还原成裸引号，
// 字符串被提前截断（description 含 \" 时值丢失后半段）。
```

## app/src/main/java/com/sproot/manager/core/Models.kt

```text
/** 日志级别（与 UI 配色一一对应） */
/** 单条日志；timeMs 为 epoch millis */
/** 修补流水线阶段。UI 进度条直接映射该枚举，避免"闪一下就没"的观感。 */
/** 修补模式（借鉴 APatch PatchMode，先落地前两种，后两种占位禁用） */
/**
 * 修补页 UI 状态。
 *
 * 设计铁律（来自旧版失败根因）：
 *  - [errorTitle]/[errorDetail] 一旦写入，**不得**因阶段变化被清空；只有用户点"重置"才清。
 *  - [logPath] 始终指向落盘日志，失败后用户可复读/分享。
 */
/** 引擎 NDJSON 自报的原始 phase（read_input…write_output）；空=还没收到事件 */
/** 引擎自报 pct（0..100）；-1=还没收到事件 */
// P2 双镜像：init_boot.img（可选；ramdisk 的权威落点，D-12）
/** 本次修补产物的应用内真实路径（供 root 直接安装 dd 使用；成功后工作目录才清理）。 */
// D6 AVB 断言结果
// D1 开机自启注入结果
/** 能力自检条目（入口自检 + 每次修补前必查） */
/**
 * 引擎 NDJSON 进度事件里的 `phase` → 中文（UI 直接展示，避免用户看到 read_input）。
 *
 * 引擎契约（engine/src/skroot_patch_main.cpp emit_progress）：
 * ```
 * read_input 0→5 → parse_kallsyms 5→15 → derive_offsets 20→30 → locate_init_cred 35
 * → patch_cfi_huawei 40 → patch_hooks 50 → embed_key 80 → write_output 95 → done 100
 * ```
 */
/** 修补引擎 JNI 返回码（与 SPROOT-DOC-C1 §3 退出码枚举一致） */
/** 码 → 给人看的解释；未知码回退为通用描述，绝不吞掉原始码。 */
```

## app/src/main/java/com/sproot/manager/core/ModuleExitCode.kt

```text
/**
 * 模块子命令退出码（sys-guard 定稿，NEW-DOC-05 §3.1.2）
 *
 * 0 成功｜2 用法｜110 输入不存在｜111 zip 损坏｜112 module.prop 缺失/字段非法｜
 * 113 不安全 zip（zip-slip/符号链接）｜114 超限（zip>512MiB / 解压>1GiB / 条目>10万）｜
 * 115 磁盘不足｜116 id 冲突｜120 安装脚本失败｜121 解包/IO（含 booting 门禁）｜
 * 122 state 写入失败｜124 超时｜125 提权失败｜126/127 部署类。
 *
 * UI 铁律：原始码与服务端 `error` 字段原样展示，映射只做「补充解释」，不覆盖原文。
 */
/** 码 → (可能原因, 建议动作)；未知码返回 null，由关键字回退逻辑处理 */
```

## app/src/main/java/com/sproot/manager/core/ModuleFailureHints.kt

```text
/**
 * 模块操作失败 → 中文可操作提示（延续 G-04：原始码/原始输出 + 可读文案一起给）。
 *
 * 输入是 **exit code + apd 的原始 stdout/stderr**（不依赖其 `--json` schema 是否定稿），
 * 通过关键字匹配给出「可能原因 + 建议动作」。匹配不到时给通用提示并保留原始输出，
 * **绝不置信度臆断**：每条提示都标注依据（命中的关键字或退出码）。
 */
/**
     * @param operation 人类可读操作名（"安装"/"卸载"/"启用"/"禁用"/"读取列表"）
     * @param keyHint 125 时的精确诊断（KeyMatch.escalationExplanation，裁决②）；
     *                null 时退回通用文案。调用方（有 context 的页面/仓库）传参。
     */
// ---- 先按退出码给确定性的提示（模块子命令码表 NEW-DOC-05 §3.1.2，优先级最高） ----
// 125 的 action 用 keyHint 覆盖（若提供）——统一 5 个 125 出口的精确文案。
// ---- 再按原始输出关键字匹配（schema 未定稿也能工作） ----
```

## app/src/main/java/com/sproot/manager/core/Modules.kt

```text
/**
 * 模块列表模型与解析（`apd module list --json`）。
 *
 * ## Schema v1 定稿（sys-guard 2026-11-08 确认，v2 commit 8b28e87）
 * ```json
 * [
 *   {
 *     "id": "magisk-module-id",
 *     "name": "显示名",
 *     "version": "1.2.3",
 *     "versionCode": 12,
 *     "author": "作者",
 *     "description": "一句话描述",
 *     "enabled": true,
 *     "update_pending": false,
 *     "install_status": "installed"   // v2 待定字段（客户端占位解析，缺失忽略）
 *   }
 * ]
 * ```
 * 解析策略：**容忍缺字段**（缺失显示 "—"），未知字段忽略；解析失败时把**原始 stdout 全文**
 * 展示给用户（绝不静默吞掉，旧版"闪一下"的反面）。
 *
 * ## 写操作（契约 v1.1 §8.3 + sys-guard 计划中的子命令）
 * - `apd module install <zip路径> [--json]`（路径由 App 复制到私有 cache 后传入）
 * - `apd module uninstall <id> [--json]`
 * - `apd module enable|disable <id>`
 * 全部经 `root-exec`；子命令的 `--json` 输出 schema 未定稿时，客户端**只依赖 exit code**
 * 并把原始 stdout/stderr 常驻展示（schema 定稿后再解析进度/失败码）。
 */
/**
     * `module.prop` 带 `metamodule=1|true`（契约 v1.1 §3.1.1）。
     *
     * 管理器用它给模块行打 `META` 徽章、并在卸载时给出「元模块被移除会导致所有模块挂载失效」
     * 的额外警告。默认 false：v1.0 后端不下发此键时按普通模块处理（安全方向 —— 少打一个
     * 徽章，胜过把普通模块误标成元模块）。
     */
/**
     * 已写 `remove` 标志文件 —— 卸载已排期，**下次重启生效**，此刻模块仍在运行。
     *
     * 这是 UI 上「卸载」与「撤销卸载」的**唯一正确判据**。v1.0 后端没有这个键，早期实现只能
     * 拿 `install_status` 字符串里是否含 "remove" 去猜，而真实 `apd module list --json`
     * 从不下发 `install_status`（该字段恒为空串）→ 撤销卸载入口永远不出现。
     */
/**
     * 模块目录里有 `action.sh` 或 `<id>.lua`，即 `apd module action <id>` 有东西可跑。
     *
     * 没有它就无法判断是否渲染「运行 action」按钮；对无脚本模块调用 `module action`
     * 必然失败，所以宁可不下发按钮。
     */
/** 行文需要删除线（卸载已排期）时的统一判据，避免各处各自拼字符串。 */
/** 从 apd 的 JSON 对象解析；缺字段不外抛 */
/** 模块操作（列表/安装/卸载/启停）统一结果；成功失败都带原始输出与中文可操作提示 */
/**
 * 模块仓库：唯一入口是 `apd module ...`（经 root-exec，契约 v1.1 §8.3）。
 * App 不直接读写 /data/adb，不猜路径。
 */
/** 启用/禁用（root-exec） */
/**
     * 安装模块（zip 已由调用方复制到 App 私有 cache 并校验过）。
     * 大模块安装可能耗时数十秒，超时 300s；进度依赖 apd 的 --json（schema 待定，暂只显示阶段文案）。
     */
/** 卸载模块（root-exec） */
/**
     * 撤销已排期的卸载（`apd module undo-uninstall <id>`）。
     *
     * 为什么需要单独一个入口：`uninstall` 只写 `remove` 标志文件，真正的删除发生在**下次
     * post-fs-data**。在重启之前模块仍然完好运行，此时再点「卸载」只会重复写同一个标志，
     * 唯一有意义且不可替代的动作是**撤销**。UI 靠 [ModuleInfo.removePending] 判断该显示哪个按钮。
     */
/**
     * 运行模块自带的 action 脚本（`apd module action <id>`，即 `action.sh` 或 `<id>.lua`）。
     *
     * `module action` 本身**不输出 JSON**（脚本输出就是输出），所以这里不做 schema 解析，
     * 只依赖 exit code 并把 stdout/stderr 原样带回给调用方展示 —— 脚本可能跑几十秒，
     * 超时给到 180s。UI 用 [ModuleInfo.hasAction] 决定是否渲染入口。
     */
/** 校验用户选择的 zip：魔数 PK\x03\x04、非空、大小上限 */
// 'P' 'K'
/** 125 时的 KeyMatch 精确诊断（裁决②）；非 125 / 诊断异常返回 null（退回通用文案）。 */
```

## app/src/main/java/com/sproot/manager/core/PatchEngine.kt

```text
/**
 * SK 修补引擎（aarch64 JNI 形态）。
 *
 * ## 为什么是 .so + JNI，而不是「可执行文件」
 * 旧版根因已确证：APK 内根本没有 `skroot-patch` 可执行文件（jniLibs 为空），
 * 而且产物是宿主 x86-64 glibc ELF；即便放进去，Android 10+ 的 untrusted_app 域
 * 也不允许 exec app 数据目录（W^X/app_data_file neverallow，NEW-DOC-03 根因 R2）。
 *
 * 新方案：patcher 的 CI artifact `skroot-engine-arm64` 提供
 *  - `libskrootpatch.so`（**JNI 共享库 ET_DYN**，进程内调用；本类使用）
 *  - `skroot-patch`（裸名 CLI 可执行文件；**不进 jniLibs**，避免 ET_EXEC 混入 lib*.so）
 *  - `magiskboot`（v31.1 aarch64，打入 jniLibs 为 libmagiskboot.so 供 exec）
 *  - 校验材料：`ENGINE-META.txt` / `SYMBOLS-libskrootpatch.txt` / `SHA256SUMS`
 *
 * ## JNI ABI（引擎提供，非本项目臆造）
 * 见 `me/sproot/patch/NativeEngine.kt`：
 * ```
 * Java_me_sproot_patch_NativeEngine_patch(JNIEnv*, jclass, jstring in, jstring out,
 *                                         jstring key, jstring json, jstring workdir) -> jint
 * Java_me_sproot_patch_NativeEngine_engineVersion(JNIEnv*, jclass) -> jstring
 * ```
 * 进度**只走 `jsonSink` 的 NDJSON 文件轮询**（契约 §2.3），不依赖 stdout（JNI 下不可见）。
 *
 * ## 失败语义
 * 引擎缺失时 [ensureLoaded] 返回**可读错误**而不是抛异常——UI 必须把它当成
 * 一等公民的失败态展示（这就是旧版"一闪即退"的反面）。
 * 失败时引擎不得留下 out 文件（C1 §3 铁律），Kotlin 侧仍二次校验。
 */
/** 正式名：libskrootpatch.so（JNI 共享库；patcher 已统一命名） */
/** 引擎 ABI 版本（与 patcher 侧一致；变化时同步本文档） */
/** @return null 表示加载成功；否则返回完整的失败原因（含绝对路径与排查建议）。 */
/**
     * 调用修补引擎（阻塞直到完成）。调用方必须放在后台线程。
     * 成功返回 0；失败返回契约退出码。
     */
/** 引擎最后错误：优先 report.json 的 errors，其次原始 report 前 2KB */
/** 引擎最后生成的 Root 密钥（report.json 的 root_key 字段） */
/** 从 JSON 里粗略取数组/字符串字段（避免为报告引入序列化依赖） */
```

## app/src/main/java/com/sproot/manager/core/PatchPipeline.kt

```text
/**
 * 手机本地修补流水线（SPROOT-DOC-C1 的"调用方"职责）。
 *
 * ```
 * 选 boot.img
 *   → ①环境自检（ABI / 引擎 / magiskboot / 存储 / 密钥 / 输入魔数）
 *   → ②复制到 cache 工作目录 + sha1 内容寻址备份
 *   → ③magiskboot unpack → kernel
 *   → ④kernel 若仍压缩 → magiskboot decompress → kernel.raw
 *   → ⑤PatchEngine.patch(kernel.raw → kernel.patched)  ← 47 字符内核密钥在此注入（JNI，无需 root；引擎入参补 48）
 *   → ⑥kernel.patched 若原为压缩 → magiskboot compress=<fmt>
 *   → ⑦magiskboot repack → new-boot.img
 *   → ⑧校验（产物存在 / 内核等长 / sha256 / 与输入不同）→ 导出 Downloads/SPRoot/
 *   → ⑨状态机置「已修补·待刷入」（用户确认刷入后才进「已刷入·待重启」）
 * ```
 *
 * 设计铁律（逐条对应旧版失败根因规避清单）：
 *  ① 每步入口先自检，缺件立刻报「缺什么/在哪/怎么修」，绝不静默跳过；
 *  ③ 全程离线：不下载任何东西，所需二进制必须随 APK 分发；
 *  ⑤ 失败即写日志文件 + UI 错误区常驻（error* 只有用户点重置才清）；
 *  ⑥ 不生成也不执行任何 shell 脚本；
 *  ⑦ 成功必须验证产物存在 + 修补内核等长 + sha256 记录（并记入状态机）；
 *  ⑨ 不 exec filesDir 里的 ELF（magiskboot 在 nativeLibraryDir）；
 *  ⑩ 全部 ProcessBuilder 参数数组调用，无 sh -c 拼接。
 *
 * 本流水线**不需要 root**：只读写自己的私有目录与 Downloads。
 * 特权操作（部署/模块/授权/刷入）走 [ApdClient] 的 root-exec，两条链不混用。
 */
/** 仅用于失败时更新状态机（Application context，不会泄漏 Activity） */
/** 阶段耗时统计（结构化日志：阶段 + 耗时 + 结果） */
// ------------------------------------------------------------------ 交互
/**
     * P2 双产物：选择可选的 init_boot.img —— **只用于注入自启脚本，不做内核修补**。
     *
     * 事实（人类核实，2026-11-10）：Android 13+ 的 init_boot 分区里只有 generic ramdisk、
     * **没有 kernel**；SP 的修补是纯内核字节补丁（kallsyms→hook→shellcode→密钥），
     * 因此 init_boot 无可修补之物。它唯一的作用是承载 ramdisk，让我们把 `init.sproot.rc`
     * 注入进去，使 AP daemon 开机自启（魅族 21 的 boot.ramdisk_size=0，ramdisk 在 init_boot）。
     */
/** 重置为初始态（唯一允许清空错误信息的入口） */
// ------------------------------------------------------------------ 主流程
// 关键：把 Application context 落到**字段**上（局部 val 同名会遮蔽字段）。
// finishFailure() 在后台线程、且在局部作用域之外，只能通过字段取 context；
// 此前漏了这句赋值 → 字段恒 null → InstallState.markError 是死代码，
// 修补失败不置 ERROR，主页「上次修补失败」卡永不亮（S3 缺陷）。
// 裁决①：修补开始就记当前密钥指纹（KeyMatch 三方对账的 A），防空窗。
// P2 双产物：init_boot = 自启脚本注入产物（无内核修补）；boot = 内核修补产物
// 密钥获取必须放在 try 内：此前在 try 之前 return 会跳过 finally 的 busy.set(false)，
// 导致 Keystore 失败一次后 busy 永久为 true → 本次进程内所有"开始修补"点击
// 在 start() 的 compareAndSet 处被静默忽略（修补功能锁死）。
// ---------- ① 环境自检 ----------
// ---------- ② 准备镜像 ----------
// ---------- ③ 解包 ----------
// ---------- ③.5 备份原始 kernel（magiskboot repack 用 kernel 作模板） ----------
// ⚠️ 关键坑（patcher 实测）：repack 只认工作目录里的 `kernel`，若把修补结果写到
// kernel.patched 而不覆盖 kernel，repack 会**静默**使用原始 kernel（产物看着正常，
// 实际未修补）。因此这里显式备份 kernel.orig，最后必须覆盖 kernel，并在 ⑥.5 回读断言。
// ---------- ④ 解压内核 ----------
// ---------- ⑤ 修补内核（引擎 JNI） ----------
// 新管理器识别：把管理器自身 UID 写入内核跳板，只有该 UID 能触发提权。
// ---------- ⑥ 覆盖 kernel（关键：repack 只认 kernel） ----------
// ---------- ⑥.4 P2：init_boot.img 自启脚本注入（ramdisk 的权威落点，D-12） ----------
// ⚠️ 对 init_boot **不做内核修补**（它只有 generic ramdisk、没有 kernel）：
//    这里只做「解包 → 注入 init.sproot.rc + init.rc import → repack → 回读 → AVB」。
// 真机（魅族 21）：boot 的 ramdisk_size=0，ramdisk 在 init_boot，因此 init_boot 优先注入；
// 失败/未选才回退到 boot ramdisk。产物断言与 boot 同等严格：
// ramdisk 级回读（rc/import 真在最终镜像里）+ AVB-1/2/3；
// 任一失败即中止，且**不导出任何产物**（不允许"一半成功"的半成品被刷入）。
// 回读断言（kernel 级 T-12 的 ramdisk 等价物）：rc 必须真的在最终 init_boot 镜像里
// AVB 硬断言（与 boot 同等严格）
// ---------- ⑥.5 D1：注入 AP 开机自启 rc（init.sproot.rc + init.rc import） ----------
// 目标优先级（D-12）：init_boot.img 的 ramdisk 优先，boot.img 回退。
// 双镜像时若 init_boot 已注入成功，则 boot 不再重复注入（一个落点，避免二义性）。
// 人类指令 A（2026-11-10）：自启不再依赖 ramdisk rc —— App 自己提权拉起 daemon。
// 未选择 init_boot（高级选项）时**不改 boot ramdisk**，避免无谓的 ramdisk 改动/AVB 风险。
// ---------- ⑦ 重打包 ----------
// ---------- ⑦.5 回读断言（T-12：patch 必须在最终 boot.img 里真实生效） ----------
// ---------- ⑦.6 D6：AVB 硬断言（AVB-1/2/3） ----------
// AVB-2 等长冲突且已注入 rc → 回滚 rc 重新 repack（宁可失去自启，也不产出不合规镜像）
// T-12 不能放松：对第二次产物重新回读 kernel
// ---------- 导出前全部校验（EXPORT-1 铁律：先校验完，最后连续导出） ----------
// 双产物必须"校验完 → 一次性连续导出"。若 init_boot 的产物校验放在 boot 导出
// 之后，init_boot 校验失败时 boot_patched 已经落 Downloads——"一半成功"违反
// 不允许半成品刷入的承诺（boot 和 init_boot 必须同批刷）。
// ---------- 导出（全部校验通过后，相邻执行；任一失败统一置 EXPORT_FAILED） ----------
// init_boot 先导：其失败时 boot 尚未落 Downloads，不存在"一半成功"的既成事实。
// init_boot 已导出、boot 导出失败：回滚已导出的 init_boot，不留一半
// 引擎 report 的 root_key 是**调引擎时传入的 48 字符**（47 字符 + 1 位填充），
// 内核真正内嵌的只是前 47 位。这里必须先归一到 47 再交给 kernelKeyOf，
// 否则会在 require(isValidKey) 处抛 IllegalArgumentException。
// 2026-11-11 真机实证：report 补上 root_key 字段后，kernelKeyOf(48) 直接崩，
// 表现为「产物已导出但状态机置 ERROR」的假失败。
// 引擎 report 指针（BUG-APP-7）：workDir 在 finally 会被整体删除，直接引用
// 原路径必然指向已删文件——先把 report（<5KB 小文件）复制到
// filesDir/patch-reports/<批次>.json 常驻，再写 reportPath。
// KeyMatch 对账的 A：**刷入镜像内嵌的密钥**指纹（rootKey 已 normalize 到 47）。
// 链接修补的临时下载文件在管线消费完（成功或失败）后立即清理。
// ------------------------------------------------------------ 引擎进度事件
// 容错：个别引擎实现可能只写 pct/phase 而不带 event 字段；两种都按进度处理。
// phase 缺失也不能整条丢弃（否则 UI 卡在 35% 不动），给默认文案继续推进。
// 引擎 0..100 映射到流水线 35..80（修补是主耗时段；80→100 留给回压/重打包/校验/导出）
// 单调递增：引擎事件与 stage() 可能交错写，进度绝不回退（真机反馈"卡 35%"的修复点之一）
// --------------------------------------------------------------- 工具方法
// 记录上一阶段耗时（结构化日志：阶段 + 耗时 + 结果）
/** AVB 校验结果 */
/**
     * D6 AVB 硬断言：
     *  - AVB-1：输入有 footer ⇒ 产物必须有；
     *  - AVB-2：输入有 footer ⇒ 产物总长必须严格等于输入（否则可回滚 rc 后重试）；
     *  - AVB-3：输入有 footer 且字段合法 ⇒ 内嵌 vbmeta 区段逐字节相同（打印首个差异偏移）；
     * 输入无 footer（无 AVB 厂商镜像）⇒ 仅告警（仅检查总长差异），不阻断。
     */
// AVB-1
// AVB-2
// AVB-3
// RB2：footer 本体 64B（含 reserved/version/original_image_size）必须逐字节保留。
// 只检查“尾部还能解析出 AVBf”会漏掉 footer 被改写但 vbmeta 区段未变的产物。
/** 重新 unpack 产物并回读 kernel（必要时 decompress），返回 sha256；失败返回 null */
/**
     * 导出失败（≠ 修补失败）：内核修补与全部校验已完成，产物仍在 workDir（失败现场保留），
     * 只是写 Downloads 被拒/失败。状态机置 EXPORT_FAILED（"导出待重试"），不是 ERROR——
     * 让用户知道"产物是好的，只差导出"，重新修补整条流水线即可恢复（输入相同会复用备份）。
     */
// 失败必须反映到持久化状态机（否则主页「上次修补失败」卡不亮）。
// 这里取的是**字段**：execute()/finishFailure() 都在后台线程，start() 的局部 val 不可见。
/**
     * 轮询引擎写出的 NDJSON 进度文件。
     *
     * 为什么轮询文件而不是读 stdout：引擎是 JNI 进程内调用，stdout 无法可靠捕获；
     * C1 契约本来就规定 `--json <path>` 落盘，因此文件是**唯一稳定的进度通道**。
     */
// 收尾：把剩余内容读完
```

## app/src/main/java/com/sproot/manager/core/RcInject.kt

```text
/**
 * D1 · RcInject：向 ramdisk 注入 AP 守护的开机自启 rc。
 *
 * ## 目标与优先级（D-12）
 * - **init_boot.img 的 ramdisk 优先，boot.img 回退**；两者都无 ramdisk → 跳过并记
 *   `rc_injected=false + reason=no_ramdisk`，**不算失败**。
 *
 * ## 注入内容
 * 1. 新增 `init.sproot.rc`（service 定义，启动 `/data/adb/apd daemon`）；
 * 2. 在 `init.rc` 末尾确保恰好一条 `import /init.sproot.rc`（**幂等**：已存在则不重复追加）。
 *
 * ## 实现方式（全程 magiskboot cpio，无 shell 拼接）
 * ```
 * magiskboot cpio ramdisk.cpio "exists init.rc"          # 探测
 * magiskboot cpio ramdisk.cpio "backup ramdisk.cpio.orig" ?   # 参见 Rom 备份
 * magiskboot cpio ramdisk.cpio "extract init.rc init.rc"   # 取出到 cwd
 * magiskboot cpio ramdisk.cpio "add 0750 init.rc init.rc"  # 写回
 * magiskboot cpio ramdisk.cpio "add 0644 init.sproot.rc init.sproot.rc"
 * ```
 * 注：`magiskboot cpio` 的备份/恢复命令在不同版本略有差异，这里采用**我们自己复制
 * ramdisk.cpio 文件**做回滚备份（更可控），不依赖 cpio 子命令语义。
 */
/** 权威模板在仓库中的单一来源（CI 构建时复制到 APK assets） */
/**
     * 读取权威 rc 模板。**不自行改写内容**（模板由 lead/sys-guard 维护）；
     * readonly 校验：必须含 service 定义与 boot_completed 触发器，否则视为模板异常。
     * @return (内容, 来源描述)
     */
/** 兜底模板（仅在 APK 缺 assets 时使用；保持与权威模板同样的安全设计） */
/**
     * 尝试注入。
     *
     * @param workDir magiskboot 的工作目录（repack 前）
     * @param ramdisk ramdisk.cpio 文件（存在才注入）
     * @param target "init_boot" 或 "boot"
     */
// 回滚备份：ramdisk.cpio → ramdisk.cpio.orig（只备份一次，便于回滚后再次注入幂等）
// 写本地 rc 文件（magiskboot add 从 cwd 读）：**模板原文，不做改写**
// 1) ramdisk 里是否存在 init.rc
// 2) 取出 init.rc 到 cwd（magiskboot extract 只写到当前工作目录的文件名）
// 3) 幂等：已 import 则只补 service 文件，不重复追加
// 4) 写回：init.rc + init.sproot.rc
/**
     * 回读校验（P2 双镜像的 T-12 等价断言）：把**最终产物镜像**重新 unpack，
     * 确认 ramdisk 里真的有 `init.sproot.rc`，且 `init.rc` 里确实有 import 行。
     *
     * 为什么必须回读最终镜像：注入是在 unpack 出来的 ramdisk.cpio 上做的，
     * 若 repack 静默用了原始 ramdisk（与 kernel repack 同类的坑），
     * 注入就丢失了，而 UI 还显示"已注入自启"——这正是要杜绝的"看起来成功实则无效"。
     */
/** 回滚：用 ramdisk.cpio.orig 覆盖 ramdisk.cpio（AVB-2 等长冲突时使用） */
```

## app/src/main/java/com/sproot/manager/core/Reboot.kt

```text
/**
 * 重启能力 —— 照抄 KernelSU `ui/component/rebootlistpopup/RebootListPopup.kt` 的选项表
 * 与 `ui/util/KsuCli.kt::reboot(reason)` 的执行方式，但换成 SPRoot 的执行通道。
 *
 * 为什么不是 apd 子命令：`apd/src/cli.rs` 的 `enum Commands` 里没有 reboot，
 * 整个 apd 目录源码扫 `soft-reboot|powerctl|svc power|/system/bin/reboot` 也是零命中。
 * 重启是 Android 自身的能力（`svc` / `reboot` 需要 `android.permission.REBOOT`，
 * 本 App 不申请该权限），所以只能借 root 通道执行系统二进制 —— 这正是
 * [ApdClient.rootExec] 的用途（argv 数组，不经 shell，不拼字符串）。
 *
 * 刻意**不提供「软重启」**：KSU 的 `soft_reboot` 走 `ksud soft-reboot`，依赖
 * Waitsys 守护进程 + `resetprop` 等待 `sys.boot_completed` 回 0 + 阶段脚本重跑，
 * SPRoot 没有等价物。把它降级成普通重启是「假入口」—— 用户会以为模块变更以
 * 软重启方式生效，实际是整机重启；所以宁可不出现在菜单里。
 */
/** Android 自带的重启/输入工具（系统分区，一定存在）。 */
/**
     * 一个重启选项。
     *
     * @param label 菜单文案（与 KSU 的 `reboot_*` 中文串一致）
     * @param reason 传给 `svc power reboot <reason>` 的原因；空串表示普通重启
     */
/**
     * `userspace` 是否可用 —— 与 KSU 同样用 `PowerManager.isRebootingUserspaceSupported` 判定，
     * 不可用时**不显示**该项（而不是显示了再失败）。
     */
/** 菜单项，顺序与 KSU `getRebootListOption()` 一致。 */
/**
     * 主命令 argv。空 reason 时**不能**多传一个空串 —— `svc power reboot ""` 会被
     * `svc` 当成一个空的原因参数传下去，行为随版本而异；KSU 用 shell 时
     * `svc power reboot $reason` 空串会自然塌陷成一个参数都没有。
     */
/** 兜底命令：`svc` 在某些 ROM 上被裁掉或拒绝时退回 `reboot <reason>`。 */
/** 一次重启尝试的结论（重启成功后设备会立刻断电，通常拿不到返回值）。 */
/**
     * 执行重启。**阻塞**，必须在后台线程调用。
     *
     * @param reason 见 [Option.reason]；必须是 [options] 里出现过的值
     * @return 结论。设备真重启了的话调用方多半来不及读，UI 只把它当"失败了才有内容"的信号。
     */
// KSU 对 recovery 会先按一次电源键（KEYCODE_POWER = 26）掩盖「恢复出厂设置」提示文案，
// 这是 MIUI 的既成行为；这里照抄，但**失败不阻断**（只是文案差异）。
```

## app/src/main/java/com/sproot/manager/core/SecretStore.kt

```text
/**
 * Root 密钥的本地保险箱。
 *
 * 硬性要求（对应旧版缺陷 ⑧"release 构建 SKKeyProvider 恒 null"）：
 *  - **不得** 依赖 BuildConfig.DEBUG / debug 源集；本文件在 debug/release 行为完全一致。
 *  - 密钥用 Android Keystore 中不可导出的 AES-256 密钥加密后存 SharedPreferences；
 *    取不到、解不开时**显式报错**并允许重建，绝不返回 null 让上层静默失败。
 *
 * ## 密钥长度口径（两个 ABI 必须区分，混用会导致提权静默失败）
 *
 *  - **内核 ABI = 47 字符 + NUL**：引擎 `embed_key` 写进内核的是 `key[0:47] + '\0'`；
 *    apd 写 `/data/adb/sproot/key` 的也是 47 字节纯文本（`defs::SPROOT_KEY_FILE`）；
 *    内核拿这 47 字符做比对。
 *  - **引擎 `--key` 入参 ABI = 48 字符**：引擎先 `valid_key(size==48)`，再
 *    `write_key.erase(size-1)` 后写入 47+NUL（engine/src/skroot_patch_main.cpp）。
 *    即引擎要求 48 字符入参并**丢弃第 48 位**。
 *
 * 因此本项目统一口径：**本地存储 / apd 传输 / 内核比对一律 47 字符**；
 * 只在调用引擎时用 [engineKeyOf] 把 47 补到 48（末位填充位会被引擎丢弃）。
 * 展示与日志都写「47 字符（内核 ABI 47+NUL）」，不再出现"48 位密钥"的误导口径。
 */
/** 新管理器识别：此值不再是秘密，只作旧 apd deploy 目录命名/临时文件兼容；鉴权靠内核 manager UID。 */
/** 内核 ABI：47 字符 + NUL（存储/传输/内核比对口径） */
/** 引擎 `--key` 入参 ABI：48 字符（引擎会丢弃第 48 位） */
/** 补齐引擎入参用的填充位（必被引擎丢弃，不参与内核密钥） */
/** 本次进程内发生过"旧格式 48 字符密钥 → 自动迁移为 47"（用于一次性提示） */
/** 生成 47 字符随机内核密钥（SecureRandom；字符集与 C1 契约一致） */
/**
         * 归一化为**内核密钥**：只接受 47 字符 [A-Za-z0-9]。
         *
         * 人类要求（2026-11-10）：**一机一份、固定不变**，不做"历史 48 位兼容"；
         * 48 字符旧值由 [SecretStore.readRootKey] 一次性迁移（自动重新生成 47 字符）。
         */
/** 引擎 `--key` 入参：47 字符补到 48（末位填充位被引擎丢弃） */
/**
         * 把**引擎侧可能返回的**密钥归一到内核 ABI 的 47 字符。
         *
         * 为什么需要它（2026-11-11 真机事故）：引擎 `report.root_key` 回传的是
         * **调引擎时传入的 48 字符**（47 字符 + 1 位填充）。客户端拿到它再交给
         * [kernelKeyOf] 会因长度 48 触发 `require(isValidKey)` 抛异常 —— 表现为
         * 「产物已成功导出，但状态机置 ERROR」的假失败。
         *
         * 归一规则（与引擎 `embed_key_bytes()` 逐字节口径一致：内核只存前 47 位）：
         * - 48 字符且前 47 位合法 → 取前 47（第 48 位是填充位，本就该丢）
         * - 47 字符合法 → 原样返回
         * - 其它 → 交给 [kernelKeyOf] 报错（不做静默猜测）
         */
/**
         * 密钥指纹：sha256(密钥前 16 字符) 的 lowercase hex。
         *
         * 口径必须与 apd `version --json` 的 `key_prefix_sha256`（cli.rs print_version：
         * `sha256_hex_stdin(key 前 16 字符)`）**逐字节一致**——两边字符串直接比较，
         * 供 KeyMatch 三方对账（修补时密钥 A / 当前密钥 B / 已部署 key 文件 C）。
         * 只含 sha256 摘要、不含密钥本体或片段，写日志/持久化无泄露面
         * （与 apd 契约 "never the key or any fragment" 对齐）。
         */
/**
     * 进程内缓存（人类 2026-11-10 真机反馈：一次启动读了 5 次密钥、warn 5 次）。
     * 密钥一机一份固定不变，读一次即可；[saveRootKey]/[rotate]/[clear] 会同步更新缓存。
     */
/** 返回已有密钥；没有则生成并持久化。任何异常向上抛，由调用方展示完整错误。 */
/**
     * 读取内核密钥（**只认 47 字符**；进程内缓存）。
     *
     * - 合法 47 字符 → 直接返回并缓存；
     * - 旧格式 48 字符 → **一次性自动迁移**：重新生成 47 字符并标记 [migratedFromLegacy]
     *   （人类要求"密钥一机一份固定不变"，不再取前 47 位凑合）；
     * - 有密文但 IV 缺失 / 解密失败 / 格式损坏 → **抛异常并保留原密文**。绝不自动换钥：
     *   瞬时 Keystore 错误或密钥格式异常时，若 getOrCreate 另生成一把并覆盖，本地密钥
     *   会与已部署 `/data/adb/sproot/key`、已修补内核内嵌密钥永久失配（全部 rootExec 125）。
     *   只有显式 [rotate] 才允许替换已有密钥。
     */
/** 旧格式（48 字符）一次性迁移：重新生成 47 字符、写回、标记（不再每次启动警告）。 */
// 一次性标记：以后启动不再重复提示（人类要求：只提示一次）
// 密钥必须先可靠落盘再交给修补/部署：apply() 是异步的，进程在落盘前被杀会导致
// 下次启动重新生成另一把密钥，而已刷入内核/已导出镜像内嵌的是旧密钥（永久失配）。
/** 导出为可分享的明文文件（用户显式操作时才调用；UI 默认脱敏展示） */
```

## app/src/main/java/com/sproot/manager/ui/AppRoot.kt

```text
/** 主分页数量（首页 / 授权 / 模块 / 设置）。修补/刷入是首页触发的二级页，不是 Tab。 */
/**
 * 应用根 —— 骨架逐行对齐 KernelSU `ui/MainActivity.kt` 的 miuix 分支：
 *
 * ```
 * SPRootTheme(AppSettings)
 *  └─ CompositionLocalProvider(LocalEnableBlur, LocalModuleDescriptionMaxLines, LocalColorMode)
 *      └─ GlassMenuHost                            ← 玻璃菜单弹层宿主
 *          ├─ 修补/刷入页（二级页，首页状态卡触发）   ← KSU Home→Install/Flash 模型
 *          ├─ 关于页（二级页，设置页触发）
 *          └─ MainScreen
 *              └─ CompositionLocalProvider(LocalMainPagerState, LocalPageBackdrop)
 *                  ├─ 分屏：Scaffold + NavigationRailMiuix(glass rail) + pagerContent
 *                  └─ 手机：Scaffold(bottomBar = BottomBar(GlassNavigationBar)) + pagerContent
 *                      └─ HorizontalPager(4 页) → MainPagerPage(WithMiuixPageRailInsets) → 各页
 * ```
 *
 * 相对 KernelSU 的删减（均为与 miuix 版式无关、或 SPRoot 无对应能力的部分）：
 *  - `Material/Miuix` 双模式（SPRoot 只做 miuix）；
 *  - 浮动底栏 `FloatingBottomBar`（KSU 靠 `Natives.isFullFeatured()` 门禁，SPRoot 无此概念）；
 *  - Navigation3 全量路由（SPRoot 只有两个二级页，用 `rememberSaveable` 布尔驱动 + BackHandler，
 *    省掉 kotlinx-serialization 编译器插件，CI 风险更低）；
 *  - `GlassModalFocusHost`（KSU 用于跨 tab 焦点作用域，SPRoot 无 TV 端需求）。
 */
// 与 KSU 一致：只缩放密度，不改字体缩放（fontScale 保持系统值）。
// 系统栏明暗跟随「用户选的主题模式」，而不是系统值：选浅色/深色时图标要反过来。
// 侧栏展开时点击导航直接瞬移（省掉跨页长动画）；收起/手机态才走 spring 动画。
// 分屏模式下页面不再单独铺一层背景模糊（侧栏自己有一层 backdrop），与 KSU 一致。
// 弹层（GlassPopup / GlassMenuButton）专用的 backdrop：供 LocalPageBackdrop 使用。
// 底栏 / 侧栏角标：由授权页与模块页在自己拿到数据后上报，AppRoot 不重复拉取。
/**
 * 侧栏动画期间冻结离屏页的 inset，避免所有预加载页跟着逐帧重新测量。
 * 与 KSU `MainActivity.MainPagerPage` 等价：仅当页面离当前页 ≥1 屏 且侧栏正在动画时冻结。
 */
/**
 * 弹层用的 backdrop：始终存在（不受模糊开关影响），玻璃弹层即使关了页面模糊也仍能取到模糊源；
 * 开关只影响页面顶栏/底栏是否叠加玻璃材质。
 */
/**
 * 边到边 + 系统栏明暗，全部跟随「用户选的主题模式」而不是系统值 —— 否则用户在设置里选
 * 「浅色」时，深色系统下的状态栏图标仍是浅色，白底白字看不见。
 *
 * `enableEdgeToEdge` 需要一个 `ComponentActivity` 接收者，这里通过 `LocalActivity` 拿；
 * 明暗靠 `SystemBarStyle.auto` 的 `detectDarkMode` 回调传入主题判断结果，
 * 不额外依赖 androidx.core 的 `WindowInsetsControllerCompat`。
 */
```

## app/src/main/java/com/sproot/manager/ui/component/KeyEventBlocker.kt

```text
/**
 * 逐行移植 KernelSU `ui/component/KeyEventBlocker.kt`（46 行）。
 *
 * `moveFocusOnTab`：物理键盘 Tab 键在 Android 上默认不进 Compose 焦点系统，导致搜索框里
 * 按 Tab 无法跳到下一个可聚焦元素。这里在 PreView 阶段拦截并手动 `moveFocus`。
 *
 * `KeyEventBlocker`：抢走焦点的空 Box，让对话框/弹层展开期间按键（尤其 Esc/Enter）
 * 不被下层页面消费。
 */
```

## app/src/main/java/com/sproot/manager/ui/component/ObserveAsEvents.kt

```text
/**
 * 逐行移植 KernelSU `ui/component/ObserveAsEvents.kt`（27 行）。
 *
 * 生命周期感知的一次性事件收集：只在 >= [minActiveState]（默认 STARTED）期间收集 [events]。
 * 与 `Channel(BUFFERED).receiveAsFlow()` 搭配，暂停期间发出的事件会缓冲、恢复时投递
 * —— SPRoot 的安装/修补进度、Snackbar 提示都应该走这条路，而不是裸 `collect`。
 *
 * 需要 `androidx.lifecycle:lifecycle-runtime-compose`（提供 `LocalLifecycleOwner`）与
 * `lifecycle-runtime-ktx`（提供 `repeatOnLifecycle`）。
 */
```

## app/src/main/java/com/sproot/manager/ui/component/ScrollToTop.kt

```text
/**
 * 逐行移植 KernelSU `ui/component/ScrollToTop.kt`（90 行）。
 *
 * 排序/筛选/搜索词变化时**无闪烁**地把列表顶回首项。为什么不是简单 `scrollToTop()`：
 * LazyColumn 用 key 做位置恢复，数据源换序后会在若干帧里持续把旧 key 的位置"拽回来"，
 * 单次 `scrollToItem(0)` 会被后续帧覆盖，于是用户看到列表先跳到中间再弹回顶部。
 * 这里连续 N 帧钉住 position 0，直到列表安静（[LIST_QUIET_MILLIS] 内无变化）且
 * 不再忙碌（[isBusy]），另有 [LIST_SETTLE_TIMEOUT_MS] 兜底。
 *
 * 首次组合与导航返回不会触发（NavDisplay 重建屏幕会重置 remember），所以从二级页返回
 * 不会莫名滚到顶部。对不改变排序的动作（如下拉刷新）传一个只在此时自增的 token。
 */
/**
 * 每帧把列表钉在顶部，直到 [observedList] 安静 [LIST_QUIET_MILLIS] 且 [isBusy]() 为 false
 * （总时长受 [LIST_SETTLE_TIMEOUT_MS] 限制），用来压过 LazyColumn 基于 key 的位置恢复。
 * [observedList] 必须读一个可被 snapshot 追踪的 State（ViewModel 的 uiState 用
 * rememberUpdatedState 桥接），否则安静检测退化为固定超时。
 */
```

## app/src/main/java/com/sproot/manager/ui/component/SearchStatus.kt

```text
/**
 * 逐行移植 KernelSU `ui/component/SearchStatus.kt`（17 行）。
 *
 * 页面级搜索状态机：一个 `label`（提示语）+ `searchText`（查询串）+ `current`（展开态）
 * + `resultStatus`（结果区状态）。KSU 的每个列表页（模块/超级用户/设置）都把这一个对象
 * 放在 ViewModel 里，`Scaffold` 的标题栏、`SearchPager` 的覆盖层共用它，避免两套状态漂移。
 */
```

## app/src/main/java/com/sproot/manager/ui/component/bottombar/BottomBar.kt

```text
/** 由 `AppRoot` 提供，供底栏 / 侧栏读取当前分页状态。 */
/**
 * 逐行移植 KernelSU `ui/component/bottombar/BottomBar.kt` 的 [MainPagerState]。
 *
 * `selectedPage` 自己管，不直接读 `pagerState.currentPage`：点击切换时先乐观更新选中态，
 * 动画/瞬移结束后再用 pager 的真实页码校准。这样"手指惯性滑动"和"点击切页"不会互相打断，
 * 也不会出现指示器来回跳。
 */
/**
 * 导航项角标数据。
 *
 * 与 KSU `NavigationBadgeState` 的字段差异不是随便改的：
 *  - KSU 的 `superuserCount` 是「已授权应用数」（信息性，用 Accent 强调色）；
 *  - SPRoot 改为严格白名单后没有「待询问」状态；本字段保留 ABI（默认 0），
 *    不再由授权页上报。历史上曾用于 ASK 待授权数，Alert 色，与 KSU 的
 *    `moduleUpdatableCount`（有更新待处理）同色调语义；
 *  - KSU 有 `moduleUpdatableCount`（在线仓库可更新数），SPRoot 无 INTERNET，
 *    模块没有「可更新」概念，直接去掉。
 */
/**
 * 角标计数的「上报器」：各页在自己拿到数据后写进来，底栏 / 侧栏订阅读出去。
 *
 * 为什么不把计数提升到 `AppRoot` 统一拉：授权页与模块页各自持有自己的
 * `snapshot`（一次 `apd` 调用 + PM 枚举，几十到几百毫秒），让 `AppRoot` 再拉一遍
 * 等于把最贵的两次 IO 做双份。上报器只做状态传递，不触发任何 IO。
 */
/** 历史待询问计数槽位（严格白名单下恒为 0，保留 ABI）。 */
/** 已启用模块数。 */
/**
 * 由 `AppRoot` 提供。页面在数据到达后调用 `reportXxx()`；
 * 取不到时（如二级页、预览环境）为 null，页面侧一律 `?.reportXxx()` 跳过。
 */
/**
 * 底部导航目的地。SPRoot 把 KSU 的「超级用户」换成「授权」（root 授权名单），
 * 其余三个（首页 / 模块 / 设置）一一对应。图标全部来自 miuix symbol 可变字重集。
 */
```

## app/src/main/java/com/sproot/manager/ui/component/bottombar/BottomBarMiuix.kt

```text
/**
 * 逐行移植 KernelSU `ui/component/bottombar/BottomBarMiuix.kt`（176 行），
 * 去掉 KSU 专有的 `Natives.isFullFeatured()` 门禁与浮动底栏分支。
 *
 * 要点：
 *  - `guardedModifier` 用空 `detectTapGestures` 把底栏区域的点击全部吃掉，
 *    否则底栏下方的列表会收到穿透点击。
 *  - `padding(horizontal = 24.dp).widthIn(max = 400.dp)` 是玻璃胶囊的标准尺寸约束，
 *    窄屏铺满、宽屏居中收束。
 *  - 背景模糊走 `GlassNavigationBar(backdrop = ...)`，但我们先自己算好 [blurBackdrop]
 *    再传进去（`takeIf { isRuntimeShaderSupported() }` 保证不支持时自动退化为纯色）。
 */
```

## app/src/main/java/com/sproot/manager/ui/component/bottombar/NavigationRailMiuix.kt

```text
/** 顶栏标题随侧栏展开进度淡入：KSU 用该局部量把 `titleAlpha` 传给 `GlassTopAppBar`。 */
/** 侧栏收起时标题可用区间的左边界偏移，供 `GlassTopAppBar` 的 `centerObstructionStart` 使用。 */
/**
 * 给离屏预加载页冻结侧栏 inset：侧栏动画过程中 `progress` 每帧变化，
 * 若不冻结，所有预加载页会跟着反复测量，滑动时会抖。
 */
// 以 dp 缓存，密度与布局方向仍然作用于被冻结的页面。
/** KSU 用 SettingsRepository 持久化侧栏展开态；SPRoot 复用 ThemePrefs（SharedPreferences）。 */
/**
 * 逐行移植 KernelSU `ui/component/bottombar/NavigationRailMiuix.kt`（145 行）。
 *
 * 平板/横屏的玻璃侧栏。除导航本体外，它还负责三件"隐形"的事：
 *  1. 用 `LocalRailTitleAlpha` / `LocalRailCenterObstructionStart` 把侧栏动画进度喂给各页顶栏；
 *  2. 用 `LocalRailInsets` 把侧栏实际占用的宽度做成 `WindowInsets`，让每页内容自动让位；
 *  3. 用 `LocalSearchTopPadding` 修正搜索栏收起时的竖向偏移。
 * 另外整页内容包在 `GlassSearchHost` 里，保证搜索层始终显示在导航栏之上。
 */
```

## app/src/main/java/com/sproot/manager/ui/component/miuix/GlassListMenu.kt

```text
/**
 * 逐行移植 KernelSU `ui/component/miuix/GlassListMenu.kt`（236 行）。
 *
 * 解决的问题：Compose 弹层（`GlassTransformPopup` / 搜索覆盖层）必须画在**页面内容之上**，
 * 但如果它在列表 item 的 composition 里就地声明，会被 LazyColumn 裁剪、被相邻页遮住。
 * KSU 的做法是把弹层「提升」到顶层宿主：
 *
 * ```
 * GlassMenuHost {                     ← MainScreen 里包住全部页面
 *     page {                          ← 任意深度的页面
 *         GlassMenuButton(...)        ← 只注册入口 + 锚点
 *             └ GlassMenuLayer(menu)  ← DisposableEffect 把 content 注册进 host.entries
 *     }
 * }
 * ```
 *
 * 宿主按 `entries` 顺序在顶层重新组合这些 content，用 `zIndex` 保证「最新打开的菜单」在最上，
 * 并用 `focusProperties { canFocus = false }` 关掉未打开菜单的焦点，避免无障碍/键盘跳到隐藏层。
 *
 * [GlassSearchHost] / [GlassSearchLayer] 是同一机制的搜索版本：搜索覆盖层比菜单更大，
 * 必须能盖住整个页面（含 TopAppBar），所以单独一条局部量链，不跟菜单抢 zIndex。
 *
 * [GlassMenuState] 由宿主统一管理「同时只开一个菜单」：新菜单 `open()` 时先把上一个 `dismiss()`。
 */
/**
 * 标题栏右侧的玻璃菜单按钮（排序菜单等）：一个圆形玻璃按钮 + 锚定其下的玻璃弹层。
 * `glassPopupAnchor *` 三个修饰符负责把弹层锚在按钮正下方，并在按钮/弹层之间做锚点联动。
 */
/**
 * 菜单项。[selected] 为 null 时是普通按钮（`Role.Button`），非 null 时是单选项（`Role.RadioButton`，
 * 右侧勾选标记 + primary 高亮）。按压水波纹用 miuix 的 `MiuixIndication`，
 * 内边距通过 `ItemPressInset` 外扩再内缩，使水波纹圆角比文字区域大一圈。
 */
```

## app/src/main/java/com/sproot/manager/ui/component/miuix/GlassScreenSearch.kt

```text
/**
 * 逐行移植 KernelSU `ui/component/miuix/GlassScreenSearch.kt`（332 行）。
 *
 * 全屏玻璃搜索覆盖层。视觉/交互要点（复刻时不可简化，否则观感差一截）：
 *  - 展开/收起由 `updateTransition` 的 400ms `CubicBezier(0.2, 0.8, 0.2, 1)` 驱动，
 *    收起动画结束（alpha < 1/255）后才回调 [onExitFinished]，此时才清空查询串，避免列表闪一下空态。
 *  - 搜索行在 `topInsets` 之上时整体上移（`translationY = -topInset * (1 - progress)`），
 *    展开过程中从状态栏下方"长"出来。
 *  - 顶部渐变模糊带高度 = 结果区的 top contentPadding + overhang，透明度随列表滚动偏移渐显，
 *    让搜索结果滑到搜索栏下方时被柔和吃掉，而不是硬裁切。
 *  - 输入框与关闭按钮共用 [SearchPillBackground]：底色 + 玻璃 + 阴影三层，玻璃层用
 *    `compositingStrategy = ModulateAlpha` 保证淡入时 alpha 正确。
 *  - 手势：本体吞掉横向拖动（避免触发 HorizontalPager 切页），纵向留给列表；点击空白收起 IME。
 *  - 返回键走 `NavigationBackHandler`（androidx.navigationevent），与系统预测性返回一致。
 */
// IME 编辑与选区留在本层；查询串的"真实值"由调用方持有。
// Main 阶段到达这个祖先节点时，结果行 / 列表 / 输入框都已经处理过。
// 导航系统要求"连续被消费的移动"才认领侧滑。
```

## app/src/main/java/com/sproot/manager/ui/component/miuix/ScaleDialog.kt

```text
/** 只允许数字，避免用户输入 `%` 之类导致解析失败。 */
/**
 * 界面缩放的精确输入对话框（照抄 KSU `ui/component/miuix/ScaleDialog.kt`）。
 *
 * 滑块只适合粗调，这里再给一个可直接键入百分比的入口，范围钳在 80–110。
 */
```

## app/src/main/java/com/sproot/manager/ui/component/miuix/SuperSearchBar.kt

```text
/**
 * 逐行移植 KernelSU `ui/component/miuix/SuperSearchBar.kt`（194 行）。
 *
 * 四个部件：
 *  - [deferredTopPadding]：`padding(top = …)` 的布局期版本。搜索栏顶部留白要跟导航栏展开进度
 *    联动（每帧变化），用 `padding` 会每帧重组；在 layout 阶段读 lambda 只触发重新测量。
 *  - [GlassSearchRoute]：标记「当前路由是否在前台」。只有最前面的页面允许搜索层抢焦点，
 *    否则分页预加载的后台页会跟当前页抢 IME。
 *  - [searchPageModifier]：搜索展开时把整个页面淡出（`rememberGlassSearchBarAlpha`），
 *    并锁死焦点与语义树，防止 TalkBack 读到被盖住的页面。
 *  - [SearchPager]：把「默认列表」与「搜索结果列表」放在同一个 `GlassSearchLayer` 里，
 *    由 [SearchStatus.resultStatus] 切换，共用同一个 [LazyListState]（滚动手感连续）。
 */
/** 侧边导航栏收起时，搜索栏额外要下移的距离（由 `NavigationRailMiuix` 提供）。 */
// 高于本路由的 chrome，但仍在它的导航变换之内。
// 跟分页入口一起保存：来回切页不会重启输入法。
```

## app/src/main/java/com/sproot/manager/ui/component/miuix/effect/BgEffectBackground.kt

```text
// 镜像自 compose-miuix-ui 示例。
```

## app/src/main/java/com/sproot/manager/ui/component/miuix/effect/BgEffectConfig.kt

```text
// 镜像自 compose-miuix-ui 示例。
```

## app/src/main/java/com/sproot/manager/ui/component/miuix/effect/BgEffectModifier.kt

```text
// 镜像自 compose-miuix-ui 示例。
```

## app/src/main/java/com/sproot/manager/ui/component/miuix/effect/BgEffectPainter.kt

```text
// 镜像自 compose-miuix-ui 示例。
```

## app/src/main/java/com/sproot/manager/ui/component/miuix/effect/DeviceType.kt

```text
// 镜像自 compose-miuix-ui 示例（与 KernelSU ui/component/miuix/effect/DeviceType.kt 逐行一致）。
/** 背景着色器预设的设备类型：手机与平板用不同配色点位。 */
```

## app/src/main/java/com/sproot/manager/ui/component/miuix/effect/OS3BgFrag.kt

```text
// 镜像自 compose-miuix-ui 示例：OS3 风格动态背景的 AGSL 片段着色器源码（原样保留，勿改）。
```

## app/src/main/java/com/sproot/manager/ui/components/ConfirmDialog.kt

```text
/**
 * 确认对话框 —— 结构照抄 KernelSU `ui/component/dialog/DialogMiuix.kt`
 * 的 `ConfirmDialogMiuix`（去掉 registry/markdown/back 事件等 KSU 专有部分）。
 */
```

## app/src/main/java/com/sproot/manager/ui/components/RebootMenu.kt

```text
/**
 * 顶栏重启菜单 —— 版式照抄 KernelSU
 * `ui/component/rebootlistpopup/RebootListPopupMiuix.kt`：`Close2` 玻璃按钮 + 锚定弹层，
 * 每项一个 [GlassPopupItem]。
 *
 * 与 KSU 的三处差异，都是后端能力决定的，不是省事：
 *  1. **没有「软重启」**：KSU 的 `soft_reboot` 走 `ksud soft-reboot`（Waitsys 守护进程 +
 *     `resetprop` 等 `sys.boot_completed` 回 0 + 重跑阶段脚本），SPRoot 无等价物。
 *     把它降级成普通重启会变成假入口，用户会以为变更以软重启方式生效 —— 所以整项不出现。
 *  2. **「用户空间重启」按 `PowerManager.isRebootingUserspaceSupported` 决定是否出现**，
 *     与 KSU 完全一致（系统不支持时出现了也只会失败）。
 *  3. **每一项都先过确认框**：KSU 只在越狱模式对普通重启确认；SPRoot 没有越狱/晚加载模式，
 *     但重启是会中断一切正在进行的模块安装动作的破坏性操作，所以一律二次确认。
 *
 * 执行通道见 [Reboot]：`ApdClient.rootExec` 直接 exec `/system/bin/svc`（argv 数组，不经 shell）。
 */
// 选项表只算一次：userspace 支持性在一次会话内不会变，重建菜单没必要重新问系统
// Toast 必须在有 Looper 的线程上构造（2026-11-11 真机崩溃
// crash-20261111-065108-576.txt：Can't toast on a thread that has
// not called Looper.prepare()）。文案先在后台拼好，再 post 到主线程。
/** 每个选项的确认文案：写清"会发生什么"，不含糊。 */
```

## app/src/main/java/com/sproot/manager/ui/components/StatusTag.kt

```text
/**
 * 状态小标签：照抄 KernelSU `ui/component/statustag/StatusTagMiuix.kt`。
 * 用于首页状态卡右下角/标题旁的 "LKM / GKI / SK" 这类模式标签。
 */
```

## app/src/main/java/com/sproot/manager/ui/components/WarningCard.kt

```text
/** 提示级别：照抄 KernelSU `ui/component/WarningLevel.kt`。 */
/**
 * 提示卡片：照抄 KernelSU `ui/component/miuix/WarningCard.kt`。
 *
 * 铁律：**正常初始态**（例如 AP 尚未部署）用 [WarningLevel.Notice]，
 * 不能红着说"失败/未通过"，否则用户会把正常状态误判成故障。
 */
```

## app/src/main/java/com/sproot/manager/ui/pages/AboutPage.kt

```text
/**
 * 关于页 —— 版式逐行照抄 KernelSU `ui/screen/about/AboutMiuix.kt`：
 *
 * ```
 * Scaffold(GlassTopAppBar ← 滚动时才显出标题与底色)
 *  └─ Box(layerBackdrop)
 *      └─ BgEffectBackground(OS3 着色器动态背景，滚动时淡出)
 *          ├─ 视差 hero（88dp 白盒 + 140dp 前景图标 + 35sp 名称 + 14sp 版本）
 *          └─ LazyColumn
 *              ├─ item(logoSpacer)   ← 与 hero 等高的透明占位
 *              └─ item(about)        ← GlassCard + ArrowPreference 列表
 * ```
 *
 * 三处 SPRoot 侧的落地取舍：
 *  1. `BgEffectBackground` 的着色器只在 Android 15+ 且模糊开关打开时才启用，
 *     否则组件内部自动退化成纯 `Box`（同样的内容，不画背景）；
 *  2. KSU 的链接来自 `about_source_code` 的 HTML 解析；SPRoot 没有远程 Link 数据，
 *     直接硬编码为「仓库 / 上游 UI 引用 / NOTICE / 第三方组件 / magiskboot 许可」；
 *  3. KSU 的 `AboutUiState`/`AboutScreenActions` 两层在这里没有意义（只有一个静态页面），
 *     内容直接内联，签名保持 `AboutPager(onBack)` 不变。
 */
// 滚动进度：hero 完全滚出视口时为 1，用来驱动顶栏标题淡入 / 底色淡入 / 背景淡出。
// 标题在滚到 35% 之后才开始淡入，与 KSU 同参数。
// 着色器背景专用的 backdrop：与页面级 blurBackdrop 分开，避免互相覆盖。
// 三段守卫：运行时着色器支持 + 用户开关 + 系统版本（AGSL 需 Android 13，OS3 背景还需 15）。
// hero 名称的金属质感模糊配色（KSU 原值，暗色/亮色各一套三段混合）。
// ---- 视差：图标 / 名称 / 版本号三段依次淡出，位移量由各自 measured 位置算出 ----
// 资产查看器（NOTICE / 许可全文）
// ---- 视差 hero ----
// ---- 可滚动内容 ----
// 与 hero 等高的透明占位，让列表内容从 hero 下方开始
```

## app/src/main/java/com/sproot/manager/ui/pages/AuthPage.kt

```text
/**
 * 授权管理页 —— 版式逐层照抄 KernelSU `ui/screen/superuser/SuperUserMiuix.kt`：
 *
 * ```
 * Box
 *  ├─ Scaffold(GlassTopAppBar ← 左：审计日志；右：搜索 / 排序 / 更多)
 *  │   └─ PullToRefresh
 *  │       └─ LazyColumn
 *  │           ├─ GroupItem 卡             ← 图标 48dp + 分组名 + 标识 + 右侧标签 + Chevron
 *  │           └─ AnimatedVisibility       ← 同 uid 多包展开后的 SimpleAppItem 列表
 *  └─ searchStatus.SearchPager             ← GlassScreenSearch 搜索层（下拉刷新之上）
 * ```
 *
 * 相对 KernelSU 的映射：
 *  - KSU `SuperUserViewModel` + `uiState.groupedApps` → SPRoot 用 [AuthRepository.unifiedList]
 *    一次性拉全量（PM 枚举 + apd 授权态合并），页面内按 uid 分组、按 [AuthSortType] 排序；
 *  - KSU 的 `AppSortType.{NAME, PACKAGE_NAME, INSTALL_TIME, UPDATE_TIME}` 与分组优先级
 *    （已授权 → 自定义拒绝 → 同 uid 多包 → 普通）原样保留。安装/更新时间由管理器从
 *    PackageManager 补齐（[com.sproot.manager.core.AuthApp.firstInstallTime] /
 *    [com.sproot.manager.core.AuthApp.lastUpdateTime]），apd 只提供授权态；
 *  - KSU 搜索层默认展示的「最近安装」（最近一小时内安装，按安装时间倒序）同样保留；
 *  - KSU 的 `showSystemApps` → SPRoot 同样提供（「更多」菜单里的「显示系统应用」，落
 *    [com.sproot.manager.ui.util.UiPrefs]），但语义不同：SPRoot 默认只**枚举用户应用**，
 *    打开后连系统应用一起枚举（KSU 是默认枚举全部后过滤，两者最终可见集合一致）；
 *    已授权 / 带 exclude 标记的系统应用**不受该开关影响**，始终可见 —— 否则撤不掉授权；
 *  - KSU 的 `showOnlyPrimaryUserApps` → **不移植**：apd 与 SPRoot 都不区分多用户（无 `userIds`），
 *    该开关只有在 `userIds.size > 1` 时 KSU 才显示，SPRoot 里永远是空操作。
 *  - KSU 的 `actions.onOpenSulog`（独立 SU 日志页）→ SPRoot 用同文件内的 [AuthLogPager]
 *    二级页承接（`apd auth log --json`），不额外造路由。
 */
// 分层铁律（NEW-DOC-01 §3.1）：组合期不碰 Keystore、不起进程。
// getOrCreateRootKey() 会进 Keystore（首次可能生成/迁移密钥），ApdClient.status() 会做 ELF 探测，
// 两者都不能在组合期同步执行。
// 同一 uid 的授权/排除写操作必须串行且只接受一个在途意图：否则快速连点会起多个
// root-exec 线程，rootLock 的获取顺序不等于点击顺序，界面与 apd 最终状态可能相反。
// 「更多」菜单里的系统应用开关（KSU `superuserShowSystemApps`）。改动会触发一次重新枚举，
// 所以它必须在 load() 之前声明，且被 load() 读到的值走 rememberUpdatedState 避免闭包陈旧。
// 详情页可能仍开着：以后端重新读回的 uid 行对齐，撤销/失败回滚不会停留在旧乐观值。
// key 仍在 IO 线程解析时不拉列表：否则会带着 null key 白跑一次 apd。
/** 后端确认成功后，把某 uid 的本地快照对齐到权威结果。 */
// 同一 uid 下的所有包一起改：apd 是按 uid 授权的，只改一个会立刻被下一轮 load 纠正。
/** 切换「排除模块影响」。与三态授权正交：只改 exclude 列，不动 state。 */
// ---------------- 审计日志页（二级页） ----------------
// ---------------- 详情页（二级页） ----------------
// 搜索 → 按 uid 分组 → 排序。全部走 remember，避免每帧重算。
// KSU `buildRecentlyInstalledGroups`：搜索框为空时的默认结果，最近一小时安装的 uid 组，
// 按组内最新安装时间倒序。安装时间由 PackageManager 提供（apd 历史孤儿记录为 0 不进此列表）。
// 搜索层用的结果：同样的分组，但不套 filter（搜索时按全量找）。
// 枚举范围变了 → 必须重新拉一次全量（切换前已缓存的结果不含系统应用）
// ---------------- 搜索层 ----------------
// ---------------------------------------------------------------- 数据整形
/** 排序维度 —— 与 KSU `SuperUserViewModel.AppSortType` 一一对应，菜单文案照抄中文资源。 */
/** 同 uid 的多包归一组（apd 按 uid 授权，UI 也必须按 uid 聚合）。 */
/** KSU `groupRank`：已授权置顶，其次明确拒绝，再次同 uid 多包，其余按所选维度。 */
/** KSU `RECENTLY_INSTALLED_WINDOW_MILLIS`：搜索默认页只列最近一小时安装的应用。 */
/** KSU `buildRecentlyInstalledGroups` 的 SPRoot 对应物（时间由 PackageManager 提供）。 */
// ---------------------------------------------------------------- 列表项
/**
 * 应用分组行（KSU `GroupItem` 版式）：图标 48dp + 名称/标识 + 右侧状态标签 + Chevron。
 *
 * 行内**不**放授权开关：KSU 行尾只有 Chevron，点卡片进二级页再改授权；SPRoot 的
 * [AuthDetailPager] 承接同样的入口，因此这里保持与 KSU 一致，避免出现两套授权控件。
 */
/** 同 uid 展开后的单包行（KSU `SimpleAppItem`）：左侧 6dp 色条 + 卡内 BasicComponent。 */
/** 应用图标（KSU `AppIconImage` 版式）：自绘 Drawable → 解析不到回退首字母圆底。 */
/** android Drawable → Compose Painter（不引 core-ktx / Coil；直接画 native canvas）。 */
// ---------------------------------------------------------------- 详情页
/**
 * 授权详情（二级页，KSU `AppProfileMiuix` 的简化版）：
 * 应用信息卡 → 三态单选框卡 → 动作卡（审计日志 / 撤销）→ 契约字段卡。
 */
// ---------------------------------------------------------------- 审计日志页
// 点卡片看完整字段（KSU SulogDetailDialog 的对应物）。卡片里已经展示 event/decision/
// uid/cmd_name/detail 摘要，但 detail 可能很长、iso 时间也常被省略号截断，故留整屏对话框。
// 按事件类型筛选（空集 = 不过滤）。apd 的 auth log 不支持服务端过滤，故在客户端筛。
// 事件筛选（照 KSU `SulogMiuix` 顶栏的 `GlassMenuButton(Filter, …)`）。
// apd `auth log` 只有 `--limit`、没有按事件过滤的参数，所以筛选只能放客户端做：
// 一次最多取 100 条、全在内存里，过滤不产生额外 IPC。
/**
 * 单条审计日志的详情对话框（对照 KSU `sulog/SulogMiuix.kt` 的 `SulogDetailDialog`）。
 *
 * `lastEntry` 兜底是照抄 KSU 的必要动作：`GlassDialog` 关闭动画期间 `show` 已变 false、
 * `entry` 已被上层置 null，若不缓存最后一次值，对话框会在滑出过程中整块内容闪空。
 *
 * 内容包在 [SelectionContainer] 里，让用户能长按选中复制 `uid` / `cmd_name` 等字段 ——
 * 这些是排查授权问题时唯一要贴进 issue 的东西。
 */
/** 把一条日志拍平成 `键: 值` 多行文本；空字段显示 `—` 以免用户以为是漏渲染。 */
/**
 * 审计日志的事件类型（对齐 `apd/src/auth_list.rs` 里实际写入的 `event` 值）。
 *
 * 对照 KSU 的 `SulogEventFilter`：KSU 是四个内核事件类型（root_execve / su_compat /
 * ioctl_grant_root / daemon_event），SPRoot 的事件来自 apd 的授权决策链，语义不同，故按
 * apd 真实取值重新定义。**新增事件类型时这里必须同步**，否则新事件在筛选里不可见
 * （未在枚举里的事件只能靠「显示全部事件」看到）。
 */
// ---------------------------------------------------------------- 复用小组件
```

## app/src/main/java/com/sproot/manager/ui/pages/BuiltinComponentsPage.kt

```text
/**
 * 内置组件详情页 —— 从设置页以「主题」同款二级页方式打开。
 * 展示随 APK 分发的 NeoZygisk / Mountify 详细信息、安装状态与启停开关。
 */
// 读取失败保留上次可信状态，不能伪装成“全部未安装”。
```

## app/src/main/java/com/sproot/manager/ui/pages/ColorPalettePage.kt

```text
/** 「默认」+ 15 个强调色（顺序与 [keyColorOptions] 一致）。 */
/**
 * 主题二级页 —— 版式照抄 KernelSU `ui/screen/colorpalette/ColorPaletteScreenMiuix.kt`：
 * 顶部手机预览卡 → 亮暗三态分段 → 调色卡 → 效果卡 → 手势/缩放卡 → 简介行数卡。
 *
 * 相对 KSU 的删减（均为 miuix 版式无关或 SPRoot 无对应能力的部分）：
 *  - 浮动底栏（KSU 浮动底栏靠 `Natives.isFullFeatured()` 门禁，SPRoot 只有 GlassNavigationBar）；
 *  - SPEC_2026 色彩规范（miuix 的 `ThemeColorSpec` 只有 2021/2025，`Cmf` 风格退到 Spec2021）；
 *  - 预测式返回 / 侧滑返回 / 翻页手势（SPRoot 无 Navigation3 与手势路由）；
 *  - 导航角标开关（SPRoot 的角标恒为 0，开关无意义）。
 */
/** 「启用 Monet」开关：关掉时把 3/4/5 折回 0/1/2，打开时反之（与 KSU `ThemeController` 的换算一致）。 */
// 调色
// 效果
// 缩放
// 模块简介行数
/**
 * 手机外观预览卡（照抄 KSU `ThemePreviewCardMiuix`）：按真实屏幕比例画一个缩略界面，
 * 含顶栏标题、强调大卡、内容卡、侧栏/底栏，用来直观对比配色。
 */
```

## app/src/main/java/com/sproot/manager/ui/pages/HomePage.kt

```text
/**
 * 主页 —— 版式逐层照抄 KernelSU `ui/screen/home/HomeMiuix.kt`：
 *
 * ```
 * Scaffold(GlassTopAppBar)                    ← 玻璃顶栏（progressiveBlur + rail 局部量）
 *  └─ LazyColumn(12dp 横向边距, 12dp 卡片间距, overscroll = null)
 *      ├─ StatusCard                           ← 已激活绿卡 / 未修补·待刷入·失败大横幅
 *      ├─ InfoCard   设备信息卡（含管理器版本行）+ 安全状态卡
 *      └─ ActionLinks                          ← 修补内核 / 关于 SPRoot
 * ```
 *
 * 相对 KernelSU 的映射：
 *  - `ksuVersion != null` → [InstallState.Status.ACTIVE]（只有真的在跑修补后内核才算"已运行"）
 *  - `isSafeMode` / `isLateLoadMode` → SPRoot 没有内核侧安全模式，省略
 *  - `lkmMode` → SPRoot 只有 GKI 动态修补，恒为 "GKI"
 *  - `SupportLinks`（Patreon / KernelSU 官网）→ SPRoot 无外链需求，换成本地动作
 */
// 进入本页（首次 / 切回）时刷新：修补/刷入/守护状态都可能在别的页改变
/**
 * 顶栏 —— 与 KSU 一致：`GlassTopAppBar` + `progressiveBlur` + rail 的标题透明度/让位起点。
 *
 * 右侧动作与 KSU 一样**只有**一个「重启」玻璃按钮（`RebootListPopupMiuix()` 对应物
 * [RebootMenuButton]）。不额外塞更多菜单：进入本页时 [LaunchedEffect] 已自动刷新，
 * 修补入口在状态卡与页内 `ActionLinks` 里，保持 KSU 的顶栏外观。
 */
/** 主页快照：一次性在后台线程采集，避免主线程碰 Keystore / dlopen / ELF 探测。 */
/** SELinux 状态（"强制执行" / "宽容模式" / "被禁用" / "未知"），进界面时随快照一并采集。 */
/** `/proc/self/status` 的 Seccomp 值：-1 读不到，0 未启用，1 严格，2 过滤。 */
/**
         * 尽力读取 SELinux 状态：`/sys/fs/selinux/{files,enforce}` 在多数设备上对普通 App 可读；
         * 读不到就是「未知」，绝不冒充「强制」（不申请任何权限、也不起子进程）。
         */
/** 与 KSU `SystemInfo.seccompStatus` 同义的只读探测：解析 `/proc/self/status`。 */
/**
 * 状态卡 —— 三分支与 KSU 同构：
 *  1. 已激活：彩色大卡 + 左上 22sp 状态 + 右下 110dp 半透明大图标（无 GKI 字符）；
 *  2. 失败：红卡 + [BasicComponent]（错误图标 + 原因）；
 *  3. 未修补/待刷入/失败：恢复 132dp 大横幅（22sp 状态 + 管理器/引擎版本 + 110dp 图标，无 GKI 字符）。
 */
// 已安装 = 仅 ACTIVE：设备真的在运行修补后的内核。授权成功绝不等于安装成功。
/** 未修补 / 待刷入 / 失败态：与工作中绿卡同尺寸的大横幅（132dp、22sp 标题、110dp 图标）。 */
/** 已激活态：KSU 的绿色大卡版式（暗色 0xFF1A3825 / 亮色 0xFFDFFAE4 / 动态色走 secondaryContainerVariant）。 */
// 文案照抄 KSU 中文资源 R.string.home_working。
// 右下 110dp 半透明大图标
// 左上状态 + 版本行
/**
 * 信息卡 —— 与 KSU 完全同构的两张 [Card]，每行「图标 + 标题 + 值」。
 * 字段按 SPRoot 真实能力替换：内核 / 设备 / 指纹 / SELinux / Seccomp 无对应时用真实替代项。
 */
/** 单行信息：图标 + 标题 + 值（两行式），与 KSU `InfoText` 逐字一致。 */
/**
 * 动作卡 —— 对应 KSU `SupportLinks` 的位置与形状（一张卡内两个 [ArrowPreference]），
 * 但指向 SPRoot 本地页面而不是外链（本项目不申请 INTERNET 权限）。
 */
```

## app/src/main/java/com/sproot/manager/ui/pages/ModuleActionPage.kt

```text
/**
 * 模块 `action` 脚本输出的整屏日志页 —— 复刻 KernelSU `ui/screen/executemoduleaction/ExecuteModuleActionMiuix.kt`。
 *
 * 为什么要单独一页而不是列表里的一行卡片：action 脚本的输出是**任意文本**（不保证 JSON、
 * 可能上千行），列表卡片里只能截断到几百字符，用户看不到后半段就无法判断失败原因。
 * KSU 的做法是「点了 action 就进整屏滚动页，跑完给一个关闭按钮」。
 *
 * 与 KSU 的差异（后端能力决定，非版式差异）：
 *  - KSU 的 action 由 `ksud` service 边跑边推流（[text] 逐行增长），SPRoot 的
 *    `ApdClient.rootExec` 是**一次性返回**（同步 `Process.waitFor` + 双读线程），
 *    所以这里只有「运行中占位 → 结束后一次性填充」两态，没有逐行流式；
 *  - KSU 顶栏右侧是「保存日志到 Downloads」（`Symbol.Download`），SPRoot 改成
 *    「复制全部输出」（`Symbol.Copy`）—— 走剪贴板可以完全避开 Android 8~9 的
 *    `WRITE_EXTERNAL_STORAGE` 运行时权限分支，也不会因存储写失败再抛一次错误。
 *
 * @param title 顶栏标题，通常是模块名（KSU 用 `state.title`）。
 * @param text 当前已产出的输出文本；运行中为占位文案。
 * @param isRunning 是否仍在运行：为真时吞掉返回键、隐藏关闭按钮（避免用户中途离开丢掉输出）。
 * @param failed 结束态是否失败，决定状态条配色（`error` / `primary`）。
 * @param onBack 顶栏返回；运行中调用方应忽略。
 * @param onClose 关闭本页（回到模块列表）。
 */
// FAB 随滚动方向显隐：向上滚（看历史）时收起，回到顶部或往下滚时展开。
// 阈值沿 KSU 的 100dp 累计位移，避免手指微抖就闪烁。
// 运行中禁用返回：中途离开会丢掉尚未读出的输出，且后台 Thread 仍在跑。
// 日志页只用来看，不接管方向键；但音量键在滚动区里会误触发系统音量条，故拦掉。
// 输出增长时自动滚到底：脚本报错通常在最后几行。
/** 顶栏：返回 + 标题 + 复制输出。运行中把复制也留着（用户可能想先取走前半段）。 */
/** 顶部状态条：运行中（中性） / 完成（primary） / 失败（error）。 */
/** 供调用方拼装「失败时把 stderr 尾巴也带上」的输出文案（KSU 在 ViewModel 里做，这里放页面层）。 */
```

## app/src/main/java/com/sproot/manager/ui/pages/ModulesPage.kt

```text
/**
 * 模块页 —— 版式逐层照抄 KernelSU `ui/screen/module/ModuleMiuix.kt`：
 *
 * ```
 * Box
 *  ├─ Scaffold(GlassTopAppBar ← 左：手动刷新；右：搜索 / 排序)
 *  │   ├─ floatingActionButton = GlassFloatingActionButton(+)    ← 选 zip 安装
 *  │   └─ PullToRefresh → LazyColumn
 *  │        └─ ModuleItem 卡 × N（名称+META 徽章 / 版本·作者 / 可展开描述
 *  │                              / 分隔线 / 底部动作行：卸载·撤销）
 *  └─ searchStatus.SearchPager                                   ← 搜索层
 * ```
 *
 * 与 KernelSU 的差异（后端能力决定，非版式差异）：
 *  - KSU 顶栏左侧是「模块仓库」（`Symbol.Download`），SPRoot 无网络权限 → 换成手动刷新；
 *  - KSU 的 WebUI 按钮 / 检查更新按钮 / 长按建快捷方式 → SPRoot 后端无对应字段（清单里没有
 *    `webui` 与 `update_url`），整块不渲染（不留禁用假按钮）；
 *  - `metamodule` / `remove` / `action` 三键是 apd v1.1 增补的（`docs/NEW-DOC-05` §3.1.1），
 *    由 `quality/static/check_module_json_schema.py` 锁定三方键集，故徽章与动作按钮可用；
 *  - KSU 的 `magiskInstalled` 冲突分支 → SPRoot 用 apd 单后端，无 Magisk 共存场景，删除。
 */
// 分层铁律（NEW-DOC-01 §3.1）：组合期不碰 Keystore、不起进程。
// KSU `ModuleViewModel` 的两个独立排序开关：默认均为 false；落盘由 UiPrefs 承接。
// 撤销卸载结果：一行卡片即可（输出只有一个布尔结论），留在列表顶部直到下次操作。
// action 脚本输出可能上千行、不保证 JSON → 进整屏日志页（见 ModuleActionPage.kt），
// 不再塞进列表卡片截断显示。四个状态非空即表示日志页处于打开状态。
/** 选 zip → 复制到私有 cache → 校验 PK 头/大小 → apd module install。 */
// 已启用模块数 → 底栏/侧栏角标。
/**
     * 撤销卸载 —— 卸载只写标志文件，真正的删除发生在下次开机，所以重启前撤销是有意义的
     * 且**不可替代**的动作（再点卸载只是重复写同一个标志）。成功后刷新列表，让行恢复常态。
     *
     * 必须声明在详情页分支之前：Kotlin 局部函数不能后置使用（详情页的 onUndoUninstall 要用它）。
     */
/**
     * 运行模块 action 脚本，并把「打开整屏日志页」与「开始跑」原子地做完。
     *
     * 为什么不在列表里显示输出：脚本输出是任意文本（不保证 JSON、可能上千行），卡片里只能
     * 截断，用户看不到后半段就无法判断失败原因 → 复刻 KSU 的整屏日志页（ModuleActionPage.kt）。
     * `actionLogRunning` 兼作并发闸门：为真时详情页与列表行的 action 按钮都禁用。
     * 同样必须声明在详情页分支之前（Kotlin 局部函数不能后置使用）。
     */
// ---------------- action 输出整屏页（三级页，压在详情页之上） ----------------
// 输出可能上千行，列表卡片截断后用户无法判断失败原因 → 复刻 KSU 的整屏日志页。
// ---------------- 详情页（二级页） ----------------
// 元模块的警告必须单独写（KSU 用两份字符串：module_uninstall_confirm /
// metamodule_uninstall_confirm）。卸载元模块会连带影响**所有**模块，
// 并让元模块提供的能力（挂载、元安装钩子）整体失效——这是与普通模块
// 完全不同的后果，混在一句里用户会当成普通卸载点掉。
// 与 KSU `ModuleMiuix.kt` 排序菜单逐项一致：两项都是可切换的勾选开关。
// 人类要求：模块页保留，但删除「尚未安装任何模块…点击右下角 + …」空态提示。
// ---------------- 搜索层 ----------------
// ---------------------------------------------------------------- 模块条目
/**
 * 单个模块卡 —— 结构照抄 KSU `ModuleItem`：
 * 标题行（名称 + 徽章）、版本/作者行、可展开描述、分隔线、底部动作行。
 *
 * 底部动作行按后端真实字段分派（不再是「只有卸载」）：
 *  - `hasAction` → 运行 action 脚本（`Symbol.Play`）；
 *  - `removePending` → **撤销卸载**（`Symbol.Undo`，卸载已排期时唯一有意义的动作，
 *    再点「卸载」只是重复写同一个标志）；
 *  - 否则 → 卸载（`Symbol.Delete`）。
 *
 * 徽章与 KSU 一样只有 `META`（`metamodule`）；卸载排期用删除线 + 「撤销」按钮表达，
 * 更新/重启等待态禁用开关与动作，不再额外堆叠非 KSU 徽章。
 * `metamodule` / `remove` / `action` 全部来自 `apd module list --json` 的 v1.1 字段
 * （见 `docs/NEW-DOC-05` §3.1.1）。
 */
// 卸载已排期 → 整行划掉；这是唯一正确判据（v1.0 的 install_status 恒为空串）。
// 名称 + 徽章同一行：用 SubcomposeLayout 让徽章紧贴名称文字末尾（KSU 同款做法）。
// 左侧动作与 KSU `ModuleItem` 的 AnimatedVisibility 条件一致：启用、未排期卸载、
// 未处于更新/待重启态，且后端确实提供了 action 脚本才显示。KSU 在没有 WebUI/更新
// 按钮时会在播放图标旁显示「执行」文字，这里同样保留。
/**
 * 名称行：`SubcomposeLayout` 让徽章依次贴在名称文字末尾（KSU 原实现同名逻辑）。
 *
 * 支持多个徽章（META / 待重启 / 待删除）：先全部测量，再按 [badges] 顺序逐个
 * `placeRelative`。宽度不够时名称自身换行压缩（`nameMax` 扣除全部徽章宽度）。
 */
/** 描述文本：折叠 N 行 / 展开全文，高度用 Animatable 平滑过渡（KSU `ExpandableDescriptionText`）。 */
// ---------------------------------------------------------------- 详情页
/**
 * 模块详情（KSU `ModuleMiuix` 详情页的等价物）：
 * 头部信息卡 + 操作卡（启用/禁用、卸载）+ 契约字段卡。
 */
// ---------------------------------------------------------------- 小组件
/** 模块图标：后端暂无图标字段，用统一 Symbol 图标占位。 */
/** 空态：大图标 + 文案（搜索无结果与「没有安装模块」用不同文案）。 */
// ---------------------------------------------------------------- 工具
/**
 * 搜索过滤 + 排序（纯客户端计算）。
 *
 * 排序逐行对齐 KSU `ModuleViewModel.moduleComparator`：
 * 1. 已启用的元模块永远第一；
 * 2. 两个开关都开时按「启用且可执行 → 启用 → 可执行 → 其他」四档；
 * 3. 只开一个时按对应布尔分两档；都不开时同档；
 * 4. 可执行优先时第二键仍把可执行排前，最后按 id 的本地化字典序。
 *
 * KSU 的「可执行」= hasWebUi || hasActionScript；SPROOT 后端不下发 webui，故映射为 hasAction。
 */
```

## app/src/main/java/com/sproot/manager/ui/pages/PatchPage.kt

```text
/**
 * 修补页（主页触发的二级页）—— 人类指令 2026-11-10 C「大幅精简」后的形态：
 *
 * ```
 * Scaffold(GlassTopAppBar("修补内核" + 返回，滚动才显底色))
 *  └─ LazyColumn(focusRestorer, 12dp 横距, 顶部 12dp)
 *      ├─ 选择 boot.img（必选）/ init_boot.img（可选·高级）/ 重置
 *      ├─ 进度（百分比 + 进度条 + 当前阶段 + 引擎阶段）
 *      ├─ AnimatedVisibility → 错误卡（失败时展开，可收起详情/复制）
 *      ├─ AnimatedVisibility → 结果卡（完成时展开：产物路径/sha256/等长/AVB/密钥）
 *      ├─ 一行小字：点导出 TXT 日志到 Downloads/SPRoot/
 *      └─ 全宽主操作 TextButton（开始修补 / 修补中… / 重新修补）
 * ```
 *
 * 版式对齐 KernelSU `ui/screen/install/InstallMiuix.kt`：
 *  - 条件卡一律 `AnimatedVisibility(expandVertically + fadeIn)`，不做 if 直接插入/删除，
 *    否则出错或出结果时列表会「突然长出一块」把下面的按钮顶走；
 *  - 主操作是列表末尾一条全宽 `TextButton(fillMaxWidth().padding(top = 12.dp))`，
 *    而不是塞进进度卡内部（同 `InstallMiuix.kt:278`）；
 *  - 收尾 `Spacer(navigationBars + captionBar + bottomInnerPadding)`，把最后一项从手势条上推开；
 *  - `LazyColumn` 带 `focusRestorer()`，键盘/手柄焦点在列表重建后能落回原处。
 *
 * 已删除：所有说明性小字、修补模式选择（导出并给出刷入指引）、日志面板、
 * 已修补产物区块、刷入指引、两级状态标记（刷入状态改由主页「未安装/已安装」表达）。
 */
// DISPLAY_NAME 要从 DocumentsProvider 取（跨进程 IPC，慢 provider 可达数秒 → 主线程会 ANR）。
// 用后台线程（与本文件其它异步动作一致），保证用户选完文件立刻返回也不会丢选择。
// KSU InstallMiuix 的条件卡一律用 AnimatedVisibility 展开，
// 避免出错/出结果时列表「突然长出一块」把按钮顶走。
// KSU `InstallMiuix.kt:278` 的形态：主操作是列表末尾一条**全宽** TextButton，
// 不塞在进度卡里 —— 卡片会随状态换色/伸缩，按钮留在固定的相对位置更稳。
// ---------------------------------------------------------------- 选择镜像
// ---------------------------------------------------------------- 进度
// ---------------------------------------------------------------- 错误
// ---------------------------------------------------------------- 结果
/** 键值行（值用等宽字体；不再带说明性小字）。 */
// ---------------------------------------------------------------- 日志导出（页面最下方一行）
/** 人类指令（C）：页面最下方一行小字，点击导出 TXT 日志到 Downloads/SPRoot/；失败必须有提示。 */
// EXPORT-2：Android 8~9 写公共 Downloads 需运行时权限；
// 缺权限时给出可操作文案（引导授权），而不是裸 SecurityException。
// ⚠️ Toast 必须在**有 Looper 的线程**上构造。这里是后台 Thread，
// 直接 makeText 会抛 NullPointerException：
//   Can't toast on a thread that has not called Looper.prepare()
// 2026-11-11 真机崩溃依据：crash-20261111-065108-576.txt。
// 文案在后台先拼好（不跨线程持有 Throwable），再 post 到主线程显示。
/**
 * 读取 DocumentsProvider 的 DISPLAY_NAME。
 *
 * ⚠️ **必须在后台线程调用**：`contentResolver.query` 是跨进程 IPC，慢 provider（云盘/网盘
 * 的 DocumentsProvider）响应可长达数秒，在主线程调用会直接 ANR。两个 picker 回调里都用
 * `Thread { … }.start()` 调用它。
 */
```

## app/src/main/java/com/sproot/manager/ui/pages/SettingsPage.kt

```text
/**
 * 设置页 —— KSU `SettingsMiuix.kt` 的裸 Card + Preference 版式。
 *
 * 2026-12-22 精简：Root 密钥、原镜像备份、AP 部署/自检、Zygisk 组件、运行引擎自检全部移除。
 * 管理器启动时自动完成部署/配置与认证，不再向用户暴露内部机制。
 * 内置组件改为与「主题」相同的二级页入口。
 */
```

## app/src/main/java/com/sproot/manager/ui/theme/Colors.kt

```text
/**
 * 主题强调色候选（照抄 KernelSU `ui/theme/Colors.kt` 的 15 色板）。
 *
 * 存进 SharedPreferences 的是 ARGB int；0 表示「不使用固定强调色」（由 miuix 按灰阶生成）。
 */
```

## app/src/main/java/com/sproot/manager/ui/theme/MiuixTheme.kt

```text
/**
 * 全局主题（照抄 KernelSU `ui/theme/MiuixTheme.kt` 的 miuix 分支）。
 *
 * 与 KSU 的差异（均为「只抄 miuix 版」的直接结果）：
 *  - 不引入 materialkolor / material3。KSU 用 material3 的 `dynamicDarkColorScheme`
 *    取系统动态色，本项目用 miuix 自带的 [ColorSchemeMode.MonetSystem] / `MonetLight` / `MonetDark`，
 *    完全等价且不需要额外依赖；
 *  - `ColorSpec` 只有 Spec2021 / Spec2025（miuix 无 SPEC_2026），见 [ColorSpec]；
 *  - 调色板风格按 [AppSettings.paletteStyle] 走，仅在设了强调色时才有可见差异。
 */
```

## app/src/main/java/com/sproot/manager/ui/theme/Theme.kt

```text
/**
 * 主题模式（照抄 KernelSU `ui/theme/Theme.kt` 的取值集合）。
 *
 * 与 KSU 的差异：
 *  - 去掉 `DARK_AMOLED`：KSU 的 miuix 分支并不使用它（没有任何页面写入 6），
 *    保留一个永远选不到的枚举值只会误导；
 *  - Monet 取色不依赖 materialkolor / material3 —— miuix 自带
 *    `ColorSchemeMode.MonetSystem/MonetLight/MonetDark`，因此 Monet 是「模式」的一部分，
 *    与 KSU 的语义（monet 是色系来源，与非 monet 模式一一对应）保持一致。
 */
/** 切到「非 Monet」的对应模式（System→System、Light→Light、Dark→Dark）。 */
/** 切到「Monet」的对应模式，用于「启用 Monet」开关。 */
/**
 * 调色板风格（对应 miuix `ThemePaletteStyle`，取值一一对齐，含 `Cmf`）。
 */
/**
 * 色彩规范版本（对应 miuix `ThemeColorSpec`）。
 *
 * KSU 用的是 materialkolor 的 `ColorSpec.SpecVersion`（含 SPEC_2026），
 * miuix 只提供 Spec2021 / Spec2025 —— 这里退化为两值；
 * `Cmf` 风格在 miuix 里没有专门的规范，退到 Spec2021（见 [effectiveFor]）。
 */
/** 只有 Spec2025 完整支持的调色板；其余风格退回 Spec2021（对齐 KSU `supportsSpec2025`）。 */
/** 把用户选的色彩规范夹到该风格真正支持的那一档。 */
/** 设置项「主题」的完整状态。 */
/** ARGB；0 = 不使用固定强调色（miuix 默认灰阶） */
/** 调色板风格；仅 `keyColor != 0` 时生效 */
/** 色彩规范；仅 `keyColor != 0` 时生效 */
/** 玻璃模糊开关（对应 KernelSU 的「启用模糊效果」） */
/** 顶栏/底栏毛玻璃开关（由 AppSettings.enableBlur 驱动；低版本自动退化，见 util/BlurExt）。 */
/** 模块简介默认展开行数（对应 KernelSU 的 `LocalModuleDescriptionMaxLines`）。 */
```

## app/src/main/java/com/sproot/manager/ui/theme/ThemePrefs.kt

```text
/**
 * 主题与界面偏好持久化（SharedPreferences）。
 *
 * 与 KernelSU 的 `SettingsRepositoryImpl` 等价，但只存 ui 层真正会读的项：
 *  - [loadColorMode]/[saveColorMode]：跟随系统 / 浅色 / 深色（含 Monet 变体）；
 *  - [loadKeyColor]/[saveKeyColor]：强调色 ARGB（0 = 默认）；
 *  - [loadPaletteStyle]/[savePaletteStyle]、[loadColorSpec]/[saveColorSpec]：调色板风格与色彩规范；
 *  - [loadEnableBlur]/[saveEnableBlur]：是否启用玻璃模糊；
 *  - [loadNavigationRailExpanded]/[saveNavigationRailExpanded]：平板侧栏是否展开；
 *  - [loadModuleDescriptionMaxLines]/[saveModuleDescriptionMaxLines]：模块简介默认行数；
 *  - [loadPageScale]/[savePageScale]：整页缩放（0.8–1.1）。
 */
```

## app/src/main/java/com/sproot/manager/ui/util/BlurExt.kt

```text
/**
 * 逐行移植 KernelSU `ui/util/BlurExt.kt`（16 行）。
 *
 * [LocalPageBackdrop] 是玻璃弹层（`GlassPopup` / `GlassMenuButton` / `GlassTransformPopup`）
 * 取模糊源的统一入口：页面级 backdrop 由 `MainScreen` 提供一次，弹层各处 `LocalPageBackdrop.current`
 * 读取后再交给 `GlassPopup`。没有它，弹层在无 RenderEffect 设备上会拿到 null 并退化成纯色，
 * 这正是 SPRoot 旧实现里弹层「不透玻璃」的根因。
 *
 * 与旧版 `com.sproot.manager.ui.components.rememberBlurBackdrop` 的差异：
 *  - 守卫换成 `isRuntimeShaderSupported()`（KSU 用这个；`isRenderEffectSupported()` 只覆盖
 *    RenderEffect 一条路径，miuix 0.9.5 的玻璃流水线走 RuntimeShader，用旧的守卫会导致
 *    支持玻璃的设备被误判为不支持）。
 *  - backdrop 背景色用 `rememberLayerBackdrop(backgroundColor = …)` 参数传入，而不是在
 *    draw lambda 里 `drawRect`，与 KSU 一致（避免首帧闪黑）。
 */
```

## app/src/main/java/com/sproot/manager/ui/util/Clipboard.kt

```text
/**
 * 复制纯文本到剪贴板并给出 Toast 回执。
 *
 * 必须在主线程调用：`Toast.makeText(...).show()` 在未调用 `Looper.prepare()`
 * 的后台线程上会抛 `Can't toast on a thread that has not called Looper.prepare()`。
 * 页面里所有调用点都在点击回调里，天然在主线程；后台线程要做回执时请自行
 * `Handler(Looper.getMainLooper()).post { ... }`。
 */
/**
 * 脱敏展示密钥：短串全打点，长串只留前 4 与后 4。
 *
 * SPRoot 的 Root 密钥固定 47 字符，脱敏后长度不变，切换「显示/隐藏」时
 * 不会引起布局跳动。
 */
```

## app/src/main/java/com/sproot/manager/ui/util/ContentPadding.kt

```text
/**
 * 移植自 KernelSU `ui/util/ContentPadding.kt`（37 行，逐行对齐）。
 *
 * Scaffold 的 insets 会随窗口变化，直接 `PaddingValues(innerPadding.calculateTopPadding() + 6.dp, …)`
 * 会把「变化中的 insets」拍成定值，导致分屏/旋转后留白错位。用委托对象覆写单个方法，
 * 保留 insets 的惰性读取，只在旧值上叠加固定间距。
 */
// PullToRefresh 把下拉头居中在自己的边界里，只吃 top content padding。
```

## app/src/main/java/com/sproot/manager/ui/util/TopAppBarScroll.kt

```text
/**
 * 移植自 KernelSU `ui/util/TopAppBarScroll.kt`（24 行）。
 *
 * `GlassTopAppBar` 的 `isContentScrolled` 用它判断「内容是否已经顶到栏下面 / 是否在回弹」，
 * 从而平滑切换标题栏底色与阴影。
 */
/** 列表过滚时把偏移喂给 TopAppBarState，让标题栏跟随下拉回弹。 */
```

## app/src/main/java/com/sproot/manager/ui/util/UiPrefs.kt

```text
/**
 * 页面级「视图偏好」的持久化 —— 排序维度、反向排序、筛选档位这类**用户选完就该记住**的选择。
 *
 * 为什么必须落盘而不是只放在 `remember { mutableStateOf(...) }` 里：
 * 主分页用 `HorizontalPager(beyondViewportPageCount = 1)`，离开两屏之外的页面会被回收
 * （composition 销毁），`remember` 的状态随之丢失 —— 用户在第 3 页选了「按 UID 排序」，
 * 滚到第 1 页再回来就变回默认值。KSU 把这类选择存在 `SettingsRepository` 里（见
 * `SuperUserViewModel` 的 `superuserSortOption` / `showSystemApps` 等键），SPRoot 用本对象对应。
 *
 * 与 [com.sproot.manager.ui.theme.ThemePrefs] 分开是刻意的：主题偏好属于「外观」，
 * 换主题时整棵 UI 重算；这里是「列表怎么摆」，两者语义与生命周期都不同，混在一个
 * SharedPreferences 里会让 `AppSettings` 这个数据类越来越胖。
 *
 * 枚举一律**按名字**存取（不按序号）：枚举增删成员时旧值不会错位成另一个成员。
 * 读出来的名字由调用方用 `entries.firstOrNull { it.name == raw }` 自行匹配，
 * 匹配不上就回落默认值 —— 这样本对象不必知道各页面的私有枚举类型。
 *
 * 所有 setter 都是 `apply()`（异步落盘、内存立即生效），可直接写在点击回调里。
 */
// ---- 授权页（AuthPager）：排序维度 / 反向 / 显示系统应用 ----
// ---- 模块页（ModulePager）：KSU 的两个独立排序开关 ----
/** 旧版单选排序键：仅用于迁移已落盘偏好，不再写入。 */
// ---------------------------------------------------------------- 授权页
/** 返回上次选的排序维度名；从未选过返回 null（调用方回落默认项）。 */
/** 反向排序；KSU 把它并进 `superuserSortOption` 的低位，这里拆成独立键更直观。 */
/**
     * 是否在授权列表里同时显示系统应用（KSU `superuserShowSystemApps`，默认 false）。
     *
     * 默认关：一个正常手机 200+ 系统应用，全列出来会把用户真正要处理的几个用户应用淹没。
     * 但已授权的系统应用不受此开关影响（见 [com.sproot.manager.core.AuthRepository.unifiedList]）——
     * 「授权过的」必须永远可见，否则用户撤不掉。
     */
// ---------------------------------------------------------------- 模块页
/**
     * 「已启用优先」/「可执行优先」—— 照抄 KSU `SettingsRepositoryImpl` 的两个布尔偏好，
     * 默认都是 false（与 KSU 一致：默认仅按 id 排序，已启用的元模块置顶）。
     * 旧版单选值 `ENABLED_FIRST` 迁移为 enabled=true，避免升级后丢用户选择。
     */
```

## app/src/main/java/com/sproot/manager/ui/util/WindowSize.kt

```text
/**
 * 移植自 KernelSU `ui/util/WindowSize.kt`（22 行）。
 *
 * 判定是否用「侧边导航栏 + 内容右移」的分屏布局。KSU 的阈值是 **840dp 可用宽度**
 * （扣掉左右安全区后的真实宽度），比 SPRoot 旧实现里的 `widthDp >= 840 || (widthDp >= 600 && h/w < 1.2)`
 * 更贴近 Material 3 的 expand 断点。复刻以 KSU 为准。
 */
```

## app/src/main/java/me/sproot/patch/NativeEngine.kt

```text
/**
 * 修补引擎 JNI 门面（与 engine/android/jni/skroot_patch_jni.cpp 的 ABI 严格对应）。
 *
 * 符号（nm -D --defined-only libskpatchjni.so 实测）：
 * ```
 * Java_me_sproot_patch_NativeEngine_patch
 * Java_me_sproot_patch_NativeEngine_engineVersion
 * ```
 *
 * 职责边界：本类只做「Java 参数 → 引擎调用」的桥接，不含任何修补逻辑；
 * 参数语义与 CLI 契约 SPROOT-DOC-C1 §1 一一对应：
 *  - inPath   = --in（已解压 arm64 内核 Image）
 *  - outPath  = --out
 *  - key      = --key；null/空 → --gen-key
 *  - jsonSink = --json（NDJSON 进度落盘，Java 侧轮询）
 *  - workdir  = --workdir
 * 引擎内部固定追加 --quiet（stdout 在 Android 上不可见），结果一律走 json/report 文件。
 */
/**
     * 阻塞式修补。
     * @return SPROOT-DOC-C1 §3 退出码（0=成功）
     */
/** 引擎版本字符串（与 DOC-C1 §2.3 engine_version 一致） */
```
