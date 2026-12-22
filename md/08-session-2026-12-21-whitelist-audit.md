# 2026-12-21 下半场：严格白名单授权 + 管理器 / 守护 / 引擎 / 修补链审查加固

本轮由人类新指令驱动：**学习 KernelSU / APatch 的白名单式 root 授权；默认除管理器外全部读不到 root；
只有用户在授权管理中手动授予后，应用才可获得 root**。同时继续审查管理器、引擎与修补链。
仍然只在本机跑 Python 静态门禁，所有 Rust / C++ / Kotlin 编译与运行由 GitHub Actions 完成。

## 一、严格白名单授权（取代上一轮的默认 ask / 交互弹窗）

| 层 | 变化 |
|---|---|
| apd `auth_list.rs` | `AuthEntry::new` / serde 缺省从 `Ask` 改为 `Deny`；`decide` 只对显式 `allow` 放行，deny/无行/历史 ask/表损坏全部 `Deny`；`PROTECTED_UIDS` 只保留 uid 0（adb shell 2000 不再免表）；CLI `--state` 只剩 allow/deny |
| 存储迁移 | `TABLE_VERSION=2`；加载 v1 存储时把旧 `ask` 行归一化为 `deny`，`prepare_storage`/`refresh_allow_list` 持久化并记 `migrate` 审计；allow/deny 行不变 |
| 删除交互式 ask | 删除 `apd/src/auth_pending.rs`（417 行）、`auth pending/respond` 子命令、daemon 等待分支、`AUTH_PENDING_*` 常量；未授权请求立即静默拒绝，只记脱敏审计，不能再触发弹窗/挂起 |
| 管理器 | `AuthState` 只剩 ALLOW/DENY/NONE（历史 wire `ask` 按 DENY 显示）；删除 `RootRequestPrompt.kt` 与全局轮询；`AuthRepository.pending/respond`、`PendingAuthRequest` 移除；`setState` 仅接受 allow/deny；授权详情只剩允许/拒绝 + exclude；待询问角标槽位保留 ABI 但恒 0 |
| 管理器授权一致性 | `unifiedList` **只按 uid** 合并（与 `authorize(SO_PEERCRED uid)` 一致），删除包名兜底；旧 uid/重装残留的 apd 行全部作为 extras 可见、可撤销；`AuthPage` 增加按 uid 的 `busyUids` 串行闸门，同一 uid 的授权/撤销/排除同时只允许一个在途，控件禁用、成功后确认、失败重读并回读详情页 |

结果：除持有 Keystore 密钥的管理器（走 root-exec，不查表）与 uid 0 外，任何应用默认都被拒绝；
只有在「授权」页手动设为允许的 uid 才在白名单中。管理器自身不出现在已安装应用列表（`installedUserApps` 排除 selfUid）。

## 二、管理器与守护审查修复

1. **Root 密钥可靠落盘 + 不泄露前缀**（`83b86fd`）
   - `saveRootKey` 从异步 `apply()` 改同步 `commit()` 并检查返回值，失败不更新内存缓存。
   - 生成日志删除 `fresh.take(16)`（那正是隐藏目录名/密钥前 16 字符），只留 SHA-256 指纹。
2. **已有密文读取失败绝不自动换钥**（`844f399`）
   - 原 `readRootKey` 解密异常吞错返回 null，`getOrCreateRootKey` 随即生成新钥覆盖；
     瞬时 Keystore 故障也会导致本地钥与已部署 key/已修补内核永久失配（全部 rootExec 125）。
   - 现区分“无密文”与“有密文但 IV 缺失/解密失败/格式损坏”：后者抛可读异常并保留原密文；
     只有显式 `rotate()` 可替换；旧 48→47 的一次性迁移语义保留。
3. **ApdClient 输出捕获线程安全**（`844f399`）
   - `rootExec`、`direct`、`versionProbe` 的跨线程缓冲从 `StringBuilder` 改 `StringBuffer`，
     避免子进程已退出但后台子孙仍继承管道时，reader 写与主线程无锁 `toString` 的竞态。
4. **DaemonBootstrap 根侧有界启动**（`22b582b` + `844f399`）
   - 管理器改调 `root-exec --timeout 25 -- /data/adb/apd ... daemon --detach`。
   - `apd daemon --detach`：root 侧 fork 新 session，子进程正常初始化后写就绪字节；父进程最多等 10s，
     未见就绪/EOF 就由 root `kill(-pid, SIGKILL)` 整个新 session 并 `waitpid`，不会留下半启动 daemon
     永久持 `daemon.lock`。就绪后父进程返回、root-exec 正常退出；init rc 仍使用原前台 `apd daemon`。
5. **授权 socket 抗未认证连接耗尽**（`22b582b`）
   - `MAX_AUTH_CONNECTIONS=32` + RAII `ConnectionPermit`；超限 accept 后立即关闭连接。
   - listener / 已接受 fd 改 `OwnedFd` 持有；spawn 失败或 panic 自动关闭 fd，不泄漏。
6. **模块 action 不再假成功**（`22b582b`）
   - `run_script_mode(..., strict)`：仅用户触发的 `action.sh` strict；非零退出/超时返回错误，
     CLI 非 0，管理器 `ModuleRepository.runAction` 进入失败分支；post-fs-data/services 仍 best-effort。
   - `strict_script_verdict` 纯函数单测覆盖 exit 7、timeout、exit 0 正样本及非 strict 行为。

## 三、引擎与修补链审查修复

### 3.1 织入失败必须中止（`9b105a5`，engine 自检实测）

- 根因：`PATCH_AND_CONSUME` 在 hook 返回 0 时只写 `g_patch_abort_reason`，管线从不检查；
  `patch_filldir64/audit_log_start/avc_denied/compat_filldir/do_execve` 内部入口 `patch_jump` 返回值被忽略。
  任一 hook 失败仍可能 rc=0 写出半成品内核。
- 修复：新增 `g_patch_fatal_reason` / `spr_patch_fatal`；宏在产出 0、region 偏移为空或产出大于
  `region.size`（旧实现会下溢 `size -= n`）时记 fatal 且不消费；各 hook 入口跳转失败返回 0；
  空区 `patch_jump` 失败记 fatal；`patch_kernel_handler` 末尾 fatal 非空即 `patched=false`；
  main 在 cfi/huawei 与 handler 后都检查并走 fail，不写 `--out`。
- `--self-test-doexecve` 新增 `weave_zero_result_is_fatal`、`weave_overrun_is_fatal_and_no_consume`、
  `weave_valid_result_not_fatal` 三条；CI 实测 DXRESULT 18/18 PASS。

### 3.2 Root 密钥生成改 OS CSPRNG（`9b105a5`）

- `generate_random_str` 删除可预测的 `std::mt19937_64 + steady_clock`，改读 `/dev/urandom`，
  拒绝采样（只接受 `<248`，对 62 字符集均匀），任何短读返回空串由现有校验 fail-closed。
- 影响 `--gen-key` / JNI `genKey=true` / `--self-test-keyabi` 缺省随机钥；App 主路径仍用 `SecureRandom`。
- qemu 下 KEYRESULT 27/27 PASS；最终 APK 的 `libskrootpatch.so` 含 `/dev/urandom`、不含 `mt19937`。

### 3.3 引擎输出原子写与失败清理（`9b105a5`）

- `write_file_atomic` 临时名改 `path.tmp.<pid>.<seq>`（并发写同一 `--out` 不再互踩），
  检查 write/flush/close 状态后才 rename。
- `fail()` 只删除**本次已写出**的 `--out`（`out_written`），不再删除调用方事先存在的同名文件。
- 成功路径 report 写失败不再忽略：返回 E_WRITE 并清理本次产物。

### 3.4 修补验证器假绿修复（`9c406fe`）

- `diff_runs` 跨 64KiB 块/尾部合并相邻差异：768B 连续改写不再被拆成 256+512 两段绕过 V4 >512B 阈值。
- V8：要求 `call_chain` 末项地址 == `do_execve_hook.hook_addr`；逐级在前 64 条指令内找第一条 `b/bl`
  且目标 == 下一级；无分支/不匹配/缺末跳一律 FAIL，仅单节点链 WARN 不宣称 PASS。
- 引擎 `do_execve_call_chain` 追加最后一跳 `{hook_symbol, hook_addr}`，新报告为完整
  `__arm64_sys_execve → do_execve → do_execveat_common` 三段。
- `verify_patch.py --self-test`：87 用例全符合预期；新增 V4 跨块负样本 + 3 条 V8 用例。

### 3.5 App 侧 AVB RB2（`af976f6`）

- `Elf.AvbFooter` 保留原始 64B；`PatchPipeline.checkAvb` 断言输入/输出 footer `contentEquals`
  且输出 footer `vbmetaProblem()==null`。此前只检查产物尾部仍可解析出 `AVBf`，footer 字段/reserved
  被改但 vbmeta 区段未变时会误报 AVB-OK。

## 四、CI 门禁补强

- `engine.yml` 新增 qemu-user 步骤真实执行五个隐藏自检并断言各自 PASS 行：
  `--self-test-workdir` WDRESULT、`--self-test-keyabi` KEYRESULT、`--self-test-rcvirtual` RCVRESULT、
  `--self-test-doexecve` DXRESULT、`--self-test-groups` GBREAKRESULT。
  这些自检源码注释原本写着“CI 每次必跑”，实际 workflow 从未调用；现在已实际执行。
- `LICENSES.md` 按新内容更新 7 个引擎上游衍生文件 LF sha256/大小，4 个新增修改的 .cpp 从 §2.1 移入 §2.2；
  `check_licenses.py RESULT: ALL PASS`，License attribution guard 恢复绿。

## 五、提交与 CI 结果

| 提交 | 说明 |
|---|---|
| `487ac22` | apd 严格白名单、v1 ask→deny 迁移、删除交互式挂起卷 |
| `8ecd1fa` | 管理器白名单 UI/数据层，移除 RootRequestPrompt |
| `83b86fd` | SecretStore commit 落盘 + 去除隐藏前缀日志 |
| `9b105a5` | engine hook fatal、CSPRNG、原子写/清理、3 条 DX 自检 |
| `9c406fe` | verify_patch 跨块 diff + V8 末跳验证 + 自检夹具 |
| `29602e5` | LICENSES.md 引擎衍生指纹更新 |
| `af976f6` | 授权按 uid 合并/串行化；AVB footer 逐字节校验 |
| `22b582b` | apd action 严格退出、socket 上限、`daemon --detach` |
| `844f399` | SecretStore 保留失败密文、ApdClient StringBuffer、管理器接 detach、native lock |
| `fb476d4` → `30af5e4` | engine.yml 接入五项隐藏自检；修 YAML 冒号与 GBREAKRESULT 标记 |
| `97d3a9f` | 修 apd 两处 Rust 类型错误；apd CI 绿 |
| `6919f73` | native lock 升级 apd 到 97d3a9f；最终 APK + Release |

| 验证 | run | 结果 |
|---|---|---|
| apd 白名单初版 `487ac22` | 50792382552 | success；139 host tests + 1 integration |
| engine 加固 `9b105a5` | 50793375652 | success（构建、qemu 契约、T16/T12 等） |
| apd 管理器白名单 `8ecd1fa` | 50792462298 | 首次 Setup Java 遭 JetBrains API 限流；rerun 后 success |
| APK `844f399` | 50794592178 | success（Kotlin 管理器加固编译通过） |
| apd 最终 `97d3a9f` | 50794965246 | **success；142 passed; 0 failed**；集成 1 passed |
| engine 隐藏自检最终 `30af5e4` | 50795338120 | **success**：WDRESULT 13/13、KEYRESULT 27/27、RCVRESULT 43/43、DXRESULT 18/18、GBREAKRESULT 36/36、SITERESULT 12/12 |
| 最终 APK `6919f73` | 50795562677 | **success** |
| 最终 Release `6919f73` | 50795849935 | **success**：创建 `pre-6919f73`，滚动 `v2-stable` |
| 最终 docs/static | 见 `gh.py runs` | ci-static 绿；`check_licenses ALL PASS`、`verify_patch --self-test` 87/87、`apd_test_audit --gate` 142 条通过 |

过程中红过但已修的真实失败：

- `9c406fe` ci-static 红：引擎改动导致 LICENSES.md 7 个指纹漂移（`29602e5` 修）。
- `fb476d4` engine.yml 非法 YAML（步骤 name 未引号冒号），GitHub 创建名为 `.github/workflows/engine.y` 的失败 run `50794805265`。
- `844f399` apd 红：`u8.as_ptr()` 类型错误 + `if/else` Result 类型不一致（`97d3a9f` 修）。
- `97d3a9f` engine 隐藏自检全部实际 PASS，但 workflow grep 标记误写 `GBRESULT`（`30af5e4` 修为 `GBREAKRESULT`）。

## 六、最终发布产物核对

- `v2-stable` tag → `6919f73a175bca7903ea1380b1acf31eb5d26ad7`；`pre-6919f73` 6 附件 uploaded。
- `SPRoot-6919f73.apk` 16,342,821 B，SHA256
  `1ccac4601095424c5e2485b28ab394526c542888b0980186889a2b870821c215`，与 `SHA256SUMS-6919f73.txt` 一致。
- 包内 `libapd.so` 2,219,040 B sha256 `cae0c98f206317d3…`（含 `daemon --detach` / `strict whitelist` / `non-zero status` 标记）。
- 包内 `libskrootpatch.so` 3,171,040 B sha256 `bbe99e8c6ddb203c…`（含 `hook weave failed` / `/dev/urandom`，不含 `mt19937`）。
- `libmagiskboot.so` / `libbusybox.so` 哈希与 `native.lock.json` 一致；`tools/native_lock.py verify` 四组件全一致。

## 七、仍需真机验证 / 后续

- 严格白名单的真机闭环：授权 socket `SO_PEERCRED` → 未授权 deny / 手动 allow 后放行；`adb shell(2000)` 不再自动放行。
- `daemon --detach` 的 root 侧启动、失败清理与 init rc 前台模式共存（host 只覆盖就绪管道/编译，无 Android 真机）。
- 模块 action 非零/超时的真机输出是否被管理器完整展示。
- 引擎织入 fatal 的真机样本回归（现有 qemu 自检只覆盖宏与纯函数；没有样本 boot.img 的 Tier B 仍 skipped）。
- 管理器 / 引擎 / 修补链仍存在需真机验证的项（C′、AVB footer 在真实 repack 产物上的保留、overlayfs 等）。
