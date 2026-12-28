# ZS：代码注释清理前的关键约定备份

本目录保存从源码注释中迁出的重要设计约束与原文备份；第一方源码已不保留解释性注释。

## 注释清理范围与原文备份

| 批次 | 提交 | 范围 | 删除行 | 注释原文备份 |
|---|---|---|---:|---|
| 1 | `1031` | `app/src/main/java/com/sproot/manager/**`（70 个 Kotlin） | 1973 | `comments-app.md` |
| 2 | `1032` | `spd/src/*.rs`、`spd/tests/*.rs`（不含 `cli.rs`，25 个） | 约 3000 | `comments-spd.md` |
| 3 | `1033` | `quality/static/*.py`、`tools/*.py`（28 个） | 约 700 | `comments-py.md` |

剥离方法：按语言做词法扫描，只删注释、不碰字符串/字符字面量；整行注释直接删行。
每个文件剥离前后用独立的词法剥离器比较“去空白代码骨架”，完全一致才落盘。

### 有意保留的注释
- `spd/src/cli.rs` 的 clap `///` 文档注释：会编进二进制作为子命令 `about` 文本，
  `quality/static/check_apd_capabilities.py` 依赖它。
- `engine/src/patch_*.cpp/.h`、`skroot_patch_main.cpp` 等上游衍生文件及 `engine/android` 第三方代码：
  受 `LICENSES.md` 指纹与上游许可约束，未改动。
- `spd/assets/init.sproot.rc`：注释参与 `check_rc_template.py` 的反例断言。
- Python 的 shebang、`SPDX`/版权行、`# noqa`/`# type:` 等功能性指令。
- 各语言的许可证/版权头一律保留。
- `.github/workflows/*.yml` 的注释：`check_ci_wiring.py` 等门禁依据其中的接线说明，暂未清理。
- Python 文档字符串（运行时对象）未清理。

## 管理器识别（无 Root 密钥）
- 内核 do_execve 跳板嵌入：公开触发串 `SPROOTAutoAuthMa`（NUL 结尾）+ 偏移 32 处的 `manager_uid`（u32 LE）。
- 仅当 `cred->uid == manager_uid` 时才清除 cred/seccomp；其他 UID 即使知道触发串也不能提权。
- ADR 位移相对当前指令，UID 校验处必须重新计算偏移。
- spd（原 apd，`apd` 目录是指向 `spd` 的兼容符号链接）`supercall::escalate_manager()` 执行同一公开触发串；`SecretStore` 返回的 47 字符值仅为旧部署目录命名兼容，不再是秘密。
- 隐藏目录前缀取该兼容串前 16 字符 `SPROOTAutoAuthMa`，必须与内核认证块前缀一致。
- 管理器 UID 在修补时写入；重装换 UID 后需重新修补刷入。

## 修补与直接安装
- 修补流水线先完成引擎、回读、AVB footer（含 64B 原始字节）校验再导出。
- 引擎 manager-UID 模式报告使用公开兼容 token，不再生成随机 root_key。
- 直接安装仅在 root 可用时显示；先校验产物存在、当前 slot、分区容量，再 `busybox dd conv=fsync`。
- 直接安装请求必须一次性消费；普通开始修补会清除残留意图；写入期间互斥禁用。
- 链接修补仅 http/https，512MB 上限；临时 `.part` 失败清理，成功后由流水线 finally 清理缓存。

## 授权
- 严格白名单：仅显式 allow 或 uid 0；无记录/deny/历史 ask/表损坏均静默拒绝。
- 管理器通过 UID 自动认证，不依赖授权表。
- 未授权无记录请求只写脱敏审计，不创建表行、不做 fsync。

## 版本与提交
- 提交消息使用连续数字代号（1000、1001…）。
- APK workflow `sproot-build.yml` run-name 为 `runN-提交代号`；版本 `0.1.N-CI`，每次构建递增。
- 仅 GitHub Actions 编译；本机只跑 Python 静态门禁。

## 逐行审查修复（提交 1035–1041）

- spd：已禁用/待卸载模块的 Lua 不再以 root 执行；metamodule 脚本加进程组与 60s 超时；`AP_MODULE` 与模块子命令 id 统一校验，杜绝路径穿越；`root-exec --uid` 先清空附加组再降权；开机路径的 `expect` 改为错误传播；守护输出上限 16MiB、读取回包有 2s 上限、写回包有 5s 超时。
- 管理器 core：`InstallState` 状态迁移整体加锁；导出时检查 MediaStore 发布结果；`rootExec` 启动失败返回结果而非抛异常，并关闭残留管道；进度文件按 UTF-8 整行读取；直接安装写入后回读校验 sha256，失败时提示分区可能已损坏；`SecretStore` 精简为无密钥常量，删除失效的 Keystore 死代码。
- 管理器 UI：修补结果卡空值崩溃修复；链接下载改为进程级单飞、唯一临时文件与 Compose 对话框；后台线程一律使用 Application Context；授权页 busy 状态回到主线程更新；模块页启停加忙碌守卫；子页面返回键仅在当前页生效；操作失败用 Toast 提示（不恢复顶部横幅）。
- 文案：所有指向已删除的「Root 密钥」设置的提示改为管理器自动认证口径。


## 第二轮逐行审查修复（提交 1043–1049）

- 引擎（关键）：内核认证块被两处以不同字符串写入，最终镜像里的触发串与管理器、spd 使用的不一致，管理器提权必然失败；此前发布的所有无密钥版本都受影响。现已统一为 `SPROOTAutoAuthMa` 并加自检（`dx_manager_uid_*`，22/22 通过）。旧密钥模式不再被 UID 门禁误杀；`--manager-uid` 做范围校验并与 `--key` 互斥；认证块写入越界时失败而不是成功。
- 引擎：符号尾声找不到时不再跳到地址 0；按镜像缓冲区识别内核特性缓存；RET/RETAA 混用不再 `_exit` 杀死宿主；删除仓库里 22 个过期的目标文件与 x86-64 旧引擎二进制。
- spd：模块安装失败时恢复 live 目录的 disable/remove 标志与 module.prop；守护输出线程改用 poll + 停止标志，客户端派生进程占着管道时不再无限占线程。
- CI：本轮 commit 的 artifact 也必须来自成功的 run；`apksigner` 退出码不再被管道吞掉；附件上传失败会使发布失败；手动发布只取 main 分支；`version:commit` 改为与 lock 对账；`spd/assets/**` 纳入 APK 触发路径；列表检查不再受 SIGPIPE 误红。
- 工具：`tools/gh.py push` 保留经 gh-proxy.org 的推送回退。该回退会把 GitHub 令牌发给这个第三方代理；人类已知晓并明确同意继续使用。`kt_missing_imports.py` 现在能发现“调用了别的包的顶层函数却没 import”。

`v2-stable` → `7429d3c`（`run30-1049`），首次包含修正后的内核认证块。


## 第三轮逐行审查修复（提交 1052–1059）

- 管理器/引擎认证链核对：内核触发串、embed 写入、spd execve 串、隐藏目录前缀、JNI UID、verify_patch 六处逐字节一致；非管理器 UID 无法提权，JNI 路径不会产出 uid=0 的门禁镜像。
- KeyMatch 改为比较修补时记录的管理器 UID 指纹，不再因常量 token 永远显示“一致”。
- 引擎报告在 manager-UID 模式下如实标注 `stored_len=16`、`abi=token16+nul+uid@32`、embed 组名与进度文案。
- 模块安装器（installer.sh）：
  - MODID 改取 Rust 已校验的 `AP_MODULE`，并对 `$MODPATH` 等统一加引号，杜绝重复 `id=` 行导致的路径穿越与 `rm -rf` 误删；
  - `customize.sh` 与主体解压失败均 `abort`，不再把半解压模块标为成功；
  - `set_perm*`、`mktouch`、`mark_remove` 参数加引号，`find` 的 `-o` 分组修正。
- 安装暂存：Rust 预解压目录在安装脚本全部成功后才写 `.sproot_staged` 标记；`handle_updated_modules` 对无标记且非卸载的暂存目录直接清理，不再把中断安装的原始副本提升为正式模块；提升后删除标记；失败清理仅针对本次已解压的目录，不误删上次合法暂存；restorecon 同时作用于 staged 与 live 的 `system/`。
- metamodule 的 metainstall 退出码改为 `exit $?` 正确回传。
- 工作流 YAML 注释清理（214 行），原文备份 `md/ZS/comments-yml.md`；清理后全部 workflow 实测运行成功。
- `v2-stable` → `079f77e`（`run38-1059`）。


## 第四轮逐行审查（脚本/引擎边缘路径，提交 1061–1065）

- 管理器启动自检契约：`apd selftest --json` 顶层 `stage` 实际输出的是部署态（deployed/undeployed），就绪态在 `summary`，导致 DaemonBootstrap 永远识别不到 `daemon_ready`。Rust 改为 `stage=summary` 并附 `deployment`；Kotlin 同时兼容旧输出。
- 安装器：更新已禁用模块时不再提前删除 live 的 disable/remove 标志；legacy install.sh/callbacks/set_permissions/customize.sh 失败与权限设置失败均 abort；`set_perm_recursive` 不再在管道子 shell 中吞错误。
- 安装失败回滚补充恢复 live 的 `update` 标志。
- 安全模式：开机完成时自动清除 `SPROOT_SAFEMODE_FILE`（由自动 bootloop 保护写入的标记），模块 disable 标志保留供用户手动启用。
- deploy：在读取/校验 key 与 source 后才写 incomplete 标记；smoke_check 移到写 state/清标记之前。
- 认证 socket：`read_request` 增加 2 秒总时限，防止慢速逐字节发送长期占用连接。
- 引擎 rc 虚拟化：vmalloc/读取/打开/写入失败路径不再落入“改写用户 path 为未创建或半成品 /dev/user_init.rc”的代码；只有两次 kernel_write 返回值都完整才改写。
- 引擎：拒绝 `--in == --out`；`--json` sink 与 in/out/report 冲突或无法打开时显式失败；已存在输出文件在 report 写入失败时不再被删除。
- bootimg：识别 zstd/xz 为未知压缩并拒绝；AVB footer 的 original_image_size 必须覆盖 kernel 且不超过文件（去 footer），否则 repack 失败；arm64 构建脚本强制 ANDROID_API 为 >=29 的整数。
- 未修：bootimg 对其它未知压缩仍按 Raw 处理（合成 T-12 样本无 ARM64 magic，严格判断会破坏既有自检）；引擎畸形版本串 stoi 异常与符号偏移范围校验尚未改。

`v2-stable` → `20ce1cb`（`run42-1068`，含 `read_request` 2 秒总时限 `1067`）。


## 第五轮引擎边缘修复（提交 1070–1072）

- 版本解析：`KernelVersionParser::parse_version` 改为逐字符解析，拒绝空段、非数字、超长/溢出，不再抛 `std::stoi` 异常；非法版本比较返回 false。
- 符号范围：`KernelSymbolParser` / `KernelSymbolProxy` 的 `check_convert_b_insn` 对文件过小、偏移越界、`B` 跳转目标为负或超出缓冲返回 0；`KernelSymbolFinder::parse_region` 入口校验偏移在缓冲内且至少 4 字节可读，找不到尾声返回空区域。
- 压缩识别：仅当 kernel 段偏移 0x38 具有 arm64 Image 魔数 `ARM\x64` 才认作 Raw；gzip/lz4 之外的其余格式一律 Unknown 并拒绝。`verify_artifact.sh` 的 T-12 合成内核补上该魔数，保持 strict 判定与自检一致。
- 两阶段发布：新增 `stage_file` / `commit_staged`；输出与报告先各自写完整临时文件并关闭校验，再依次原子 rename 报告、输出。报告阶段失败时只清理临时文件，不再删除或覆盖调用方原有输出文件。
- `v2-stable` → `217ec7b`（`run43-1072`）。


## 第六轮启动预算与 Lua 超时（提交 1074–1075）

- post-mount 阶段改用带预算执行：common scripts 与模块脚本使用 `exec_common_scripts_bounded` / `exec_stage_script_bounded`，预算耗尽跳过剩余项并计数；不再以每脚本 60s 无预算顺序执行。
- `prune_modules_bounded(deadline)`：待卸载模块的 `uninstall.sh` 使用剩余预算（最多 60s），预算耗尽则跳过并 warn；`prune_modules()` 保持兼容。
- Lua：`run_lua_bounded` 使用 mlua hook 每 10000 条指令检查截止时间，超时返回 Lua runtime error；`wait=false` 时放到后台线程异步执行；post-fs-data 与 post-mount 的 Lua 超时取自剩余预算，daemon 的 service 阶段不再阻塞主线程。`exec_stage_lua` 默认 60s 超时。
- `v2-stable` → `d259f57`（`run44-1075`）。


## 第七轮启动预算收尾（提交 1077–1078）

- metamodule：`exec_mount_script_bounded`、`exec_metauninstall_script_bounded`、`exec_stage_script_bounded` 接受剩余预算；预算耗尽时跳过并 warn；`metauninstall.sh` 与 `exec_mount_script` 不再固定等 60 秒。原有未带 bounded 的入口保留 60 秒默认。
- event：post-fs-data 的 metamodule mount 使用 `budget.timeout_for_script`；post-mount 通过 `run_stage_budgeted` 传预算给 metamodule 与 Lua。
- `prune_modules_bounded` 的 metamodule 卸载脚本也受 deadline 约束。
- 旧版本残留：`prune_modules` 开头清理 `modules/` 下符合 `<name>.old-<pid>-<nanos>` 的垃圾目录，删除失败仅 warn。
- `v2-stable` → `40ecdbd`（`run45-1078`）。


## 回归检查（提交 1080–1081）

- 修复上一轮引入的回归：`prune_modules()` 无 deadline 调用时 metamodule 卸载脚本被误跳过；现无 deadline 时默认 60s，有 deadline 时取剩余预算。
- `DaemonBootstrap.ensure` 的自动修复分支加入 `needs_repair`（此前遗漏，自检判定需修复时不会自动 redeploy）。
- `v2-stable` → `65fdd1f`（`run47-1081`），spd 锁定 run `51321716987`。


## 第八轮深度审查修复（提交 1084–1088）

- 内置组件页：标题 Row 增加 fillMaxWidth，右侧 SwitchPreference 改普通 Switch，修复模块名被挤压成纵向逐字换行。
- 引擎：do_execve 报告 cave_addr 改为 root_key_start + 48（入口 b 实际目标），symbol 按实际选中的候选回填，不再硬编码。
- 发布：stable 发布改为先上传并逐个核验新附件、再删除旧附件、最后才 force-push tag；stable 当前引用读取失败时 fail-closed；checkout 明确按 workflow_run.head_sha；并发组统一 release-publish。
- spd：Lua 配置读写只允许单层普通文件名，阻止路径遍历；post-fs-data 的 Lua 使用剩余预算；`refresh_allow_list` 在仅 UID 迁移时也会保存；selftest 先判 incomplete 再判 undeployed，且非 clean 部署的 deployed=false、summary 优先 needs_repair；post_fs_data_start 用 boot_id 做同次开机幂等键，boot_completed 已置位时不再强制安全模式。
- `v2-stable` → `6a69041`（`run50-1088`）。


## 第九轮审查修复（提交 1090–1091）

- 引擎 bootimg：仅接受 header v3/v4；校验 ramdisk 不越界、v4 boot signature 不越界；strip-avb 的保留长度必须至少覆盖 kernel、ramdisk 与 v4 signature，否则拒绝。
- JNI `NativeEngine_patch` 增加 C++ 异常边界，异常返回 250，不让异常越过 JNI 导致宿主进程终止。
- `v2-stable` → `988ec37`（`run51-1091`）。
- 待处理：Lua 协程/阻塞调用绕过超时、已有 deny 行请求写放大、daemon --detach 重入报失败、旧隐藏 su 残留、签名 keystore 仍入库、外部 action 未钉 SHA。


## 第十轮审查修复（提交 1093–1094）

- `daemon --detach` 重入：已有实例持锁时向就绪管道写 `A`，父进程将 `Some(A)` 视为成功；不可用/非 root 写 `E` 不再被误当已启动。
- 授权请求限流：所有非 Allow 请求按 uid 每自然秒最多记账一次（涵盖已有 deny 行的应用），超限直接返回，不再反复写授权表与审计日志。
- bootimg：仅接受 v3/v4 头，校验 ramdisk 与 v4 boot signature 不越界；strip-avb 保留区间必须覆盖 kernel、ramdisk 与 signature。
- JNI `NativeEngine_patch` 加 C++ 异常边界返回 250。
- `v2-stable` → `7ac455a`（`run52-1094`）。


## 第十一轮修复（提交 1096–1099）

- 默认 workdir：引擎从不创建 `<out>.work`；若收尾时该路径已存在（例如 --in 就是它、或调用方原有目录/符号链接），不再 remove_all，改为保留并在 stderr 说明；仅不存在时执行原清理。静态 A9c 与行为矩阵 A9d 均通过。
- `v2-stable` → `cea38c9`（`run53-1099`）。


## 第十二轮修复（提交 1101–1102）

- Lua 沙箱：移除 `dofile/loadfile`、`os.execute/exit/remove/rename/tmpname`、`io.popen/tmpfile`、`package.loadlib`，降低模块逃逸与阻塞风险（协程绕过 hook 仍未彻底解决）。
- 授权记账：所有请求按 uid 每自然秒最多记录一次，允许请求也不再每次触发全表 fsync 保存；审计日志同样降频。
- `v2-stable` → `f7a1c40`（`run54-1102`）。


## 第十三轮修复（提交 1104–1105）

- DeployState 新增 `hidden_dir`（旧 state 缺失时由旧 key 文件推导）；重新部署成功后清理旧隐藏 su 目录，避免换 key 后残留旧 root 可执行副本。
- undeploy：同时按 state.hidden_dir 与当前 key 推导删除隐藏目录；所有删除改为返回成功/失败并汇总，任一关键路径删除失败时返回错误而非打印 `undeploy: ok`。
- `v2-stable` → `1b29282`（`run55-1105`）。


## 第十四轮修复（提交 1107–1108）

- selftest 守护检测要求 `/proc/<pid>` 属主为 root 且 `/proc/<pid>/exe` 指向 `/data/adb/apd`（或 deleted 同路径），并仍校验 cmdline 为 apd daemon。
- daemon_subsystems：快照 pid 必须等于当前存活守护 pid，否则 critical 失败并提示 stale snapshot；任一子系统状态非 running 即失败（gave_up/restarting/not_started 均不放过）。
- auth_socket 的 ok 仅在探针得到 EADDRINUSE（实际在监听）或未部署时为真，不再仅因 socket 名文件存在而报 ok。
- `v2-stable` → `149951a`（`run56-1108`）。


## 第十五轮修复（提交 1110–1111）

- selftest 守护进程检测要求 /proc/<pid> 属主 root 且 exe 指向 /data/adb/apd；子系统快照 pid 必须匹配存活守护，非 running 状态不再算健康；auth_socket 仅在探针 EADDRINUSE 时算 ok。
- do_execve 报告：新增 selected_base_addr，修复 PAC skip +4 后符号匹配错误；R2 自检新增 selected_addr 断言，验证 6.1+ 选 common(0x1000)、回退选 do_execve(0x2000)、5.5- 选 __do_execve_file(0x1000) 及回落 common(0x2000)，不再只查 valid()。
- `v2-stable` → `e0bbfe0`（`run57-1111`）。


## 第十六轮修复（提交 1113）

- tools/gh.py：GitHub 凭据从 git 命令行 `-c http.extraheader=...` 改为经环境 `GIT_CONFIG_COUNT/KEY_0/VALUE_0` 注入，不再出现在进程 argv；验证通过代理推送成功。gh-proxy 仍按用户要求保留回退并转发鉴权头。
- 最新正式版仍为 `e0bbfe0`（`run57-1111`），仅工具脚本变更不触发 APK。


## 第十七轮修复（提交 1115）

- 全部外部 GitHub Actions 固定到 40 位 commit SHA：checkout v4→11d5960…，download-artifact v4→d3f86a1…，setup-java v4→cf277c6…，setup-python v5→a26af69…，upload-artifact v4→ea165f8…，dtolnay/rust-toolchain stable→e3de266…，gradle/actions/setup-gradle v4→ed40850…，nttld/setup-ndk v1→ed92fe6…，Swatinem/rust-cache v2→d1527c8…。提交后 APK/engine/spd/license/ci-static/release 全部实际运行成功。
- `v2-stable` → `fcfe62d`（`run58-1115`）。


## 第十八轮构建供应链加固（提交 1117）

- Gradle wrapper 增加官方 distributionSha256Sum `4f2135b741f272acc88c168a52202a0a63fceee0cd61ee753da79694cd2b1e4b`；镜像分发包也会被 Gradle 校验。
- release 签名配置改为环境变量优先（SPROOT_KEYSTORE* 可覆盖仓库内属性），并在 Release 任务缺少完整签名配置时直接抛 GradleException，绝不静默产出 unsigned release。
- `v2-stable` → `af80a94`（`run59-1117`）。


## 第十九轮供应链校验（提交 1119）

- engine.yml 的 NDK r27c 下载后校验 Google 官方 repository2-3.xml 给出的 SHA1 `090e8083a715fdb1a3e402d0763c388abb03fb4e`（size 663,987,688）。
- qemu 静态回落二进制改为 `curl -f`、下载失败或 SHA-256 不符直接失败（不再 `|| true` 掩盖）；SHA-256 `dce64b2dc6b005485c7aa735a7ea39cb0006bf7e5badc28b324b2cd0c73d883f`（size 10,402,960）由本次从发布地址下载核对。
- engine workflow `51532057023` 在 NDK 校验通过后完整成功；仅 workflow 改动不触发 APK，最新 stable 仍为 `af80a94`。


## 第二十轮修复（提交 1121）

- engine/android/build_arm64.sh 的 build_exec/build_jni 每次构建前删除并重建各自 obj-a<API> 目录，避免改了头文件仍复用旧 .o、或删除源文件后旧对象仍被 JNI 的 find *.o 链接进产物。engine workflow `51559397147` 实际验证成功。
- 最新 stable 仍为 af80a94（仅构建脚本变化未升级版本）。


## 第二十一轮修复（提交 1123–1124）

- Lua 沙箱额外移除 `coroutine` 与 `debug` 全局，堵住标准协程不继承 hook、debug 可操纵 hook 的绕过路径。
- 工作流最小权限：sproot-build、engine、licenses、ci-static 顶部声明 `permissions: contents: read`；全部相关 workflow 实际运行成功。
- `v2-stable` → `3121efd`（`run61-1124`），spd run `51560307449`。


## 第二十二轮修复（提交 1126–1127）

- Lua 沙箱进一步移除 `io` 全局，避免模块通过 io.read/io.open(FIFO) 等阻塞式 IO 绕过指令级超时 hook；配置读写继续走受控 getConfig/setConfig。
- `v2-stable` → `20a3c37`（`run62-1127`），spd run `51562530483`。


## 第二十三轮修复（提交 1129）

- release-automation.yml：移除 job 级 GH_TOKEN，仅 Resolve target commit / Collect artifacts / Stage release files / Create-update pre-release / Move stable 这五个实际调用 gh 的步骤拥有 `GH_TOKEN: ${{ github.token }}`；其余步骤（checkout、断言、Summary 等）不再能读取写权限令牌。手动 dispatch 发布工作流 `51564036683` 实测成功。


## 第二十四轮修复（提交 1131–1132）

- engine spr_json：J(const char* = nullptr) 改为创建真正的 JSON null（此前 cJSON_CreateString(NULL) 返回 NULL，set() 静默丢弃字段）；is_null 同时识别无值与 JSON null。修复报告中 reason/target_addr 等可能缺失字段的问题。
- `v2-stable` → `613bff6`（`run63-1132`）。


## 第二十五轮修复（提交 1134–1135）

- 引擎：HookGroupsExpectedBreakdown 新增 cfi_bypass_applicable；cfi_bypass 实际产出 0 字节（内核无 CFI 符号族）时不压入空 cfi_bypass 组，并将 expected 减 1、重算 groups_expected。报告 breakdown 增字段并更新自洽校验（缺字段的旧报告按 applicable=true 兼容）。默认值保持原 14/11 计数自检不变。
- `v2-stable` → `ff197e2`（`run64-1135`）。


## 第二十六轮修复（提交 1137）

- 发布工作流：新建 pre-release 改为先 `--draft --prerelease` 创建，上传全部附件并逐个核验存在后才 `gh release edit --draft=false --prerelease` 公开；上传不完整时保留 draft，不公开半成品。已有 pre-release 的同 SHA 重跑仍走 edit+clobber。
- 手动 dispatch 发布 `51567321014` 实测成功；最新 stable 仍 `ff197e2`。


## 第二十七轮修复（提交 1139–1140）

- daemon drain_stream 在循环顶部即检查 stop 标志，不再只在 poll 超时分支检查；客户端派生持续输出的脱组进程时，drain_result 2 秒超时后设置 stop 可让线程及时退出并关闭管道，避免线程长期残留。
- `v2-stable` → `6820acf`（`run65-1140`）。


## 第二十八轮修复（提交 1142）

- 发布工作流 Assert 步骤增加 APK payload 复验：使用仓库内 check_apk_payload.py 对下载的 APK 核对锁定 apd commit、随包 native/许可/内置 zip/rc 模板结构，发布侧不再只检查 AArch64 位数。手动 dispatch `51569013677` 实测成功；本地亦对 stable 6820acf APK 运行 payload gate 全部 PASS（sha256 93e14e11…）。


## 第二十九轮修复（提交 1144）

- tools/gh.py：push 成功后更新 origin/<branch> 跟踪引用改用 `git rev-parse <branch>`，不再错误写为当前 HEAD（在非 main 分支执行默认 push 时不再污染跟踪引用）。


## 第三十轮回归测试（提交 1146–1147）

- 新增 Rust 单测：is_old_trash_name 严格识别 `.old-<digits>-<digits>`，拒绝非数字/段数不符；Lua config_path 仅接受单层普通文件名，拒绝 `../`、绝对路径、`a/b`、`.`、`..`、空串。
- spd 宿主测试审计 147 条通过；`v2-stable` → `69a122b`（`run66-1147`）。


## 第三十一轮修复（提交 1149–1150）

- spr_json：set()/push() 检查 cJSON_AddItemToObject/Array 返回值；失败时释放尚未入树的值并抛出明确 runtime_error，不再静默丢弃字段或泄漏。
- `v2-stable` → `1295a76`（`run67-1150`）。


## 第三十二轮回归测试（提交 1152–1153）

- 新增 Lua 沙箱单测：harden_sandbox 后 io/coroutine/debug/dofile/loadfile 及 os.execute/exit/remove/rename/tmpname 必须为 nil。spd 宿主测试审计 148 条通过；`v2-stable` → `4077c53`（`run68-1153`）。


## 第三十三轮修复（提交 1155–1156）

- 引擎报告：all_patch_sites[] 与 hooks[].patches[] 每项新增 superseded_by_later 布尔（后续 patch 写区间与其重叠即 true），顶层新增 superseded_patch_count；报告不再把被覆盖的写入冒充最终生效字节（原字段保留兼容，未改变既有计数/角色语义）。
- `v2-stable` → `e54d2cd`（`run69-1156`）。


## 第三十四轮修复（提交 1158–1159）

- Lua 阶段不再绑定 install_module 原生回调（删除绑定及 install_module_lua 包装），避免模块在阶段脚本中同步执行可能长时间阻塞的模块安装；安装仍通过 apd module install CLI 完成。保留 info/warn/setConfig/getConfig。
- `v2-stable` → `537d955`（`run70-1159`）。


## 第三十五轮回归测试（提交 1161–1162）

- 引擎隐藏自检新增 CFI 适用性断言：默认 applicable 时 expected=14；cfi_bypass_applicable=false 时 total 必须减为 13。engine workflow `51576679629` 实际通过。
- `v2-stable` → `0f1c3a8`（`run71-1162`）。


## 第三十六轮修复（提交 1164–1165）

- Lua 模块加载器不再把各模块目录追加进 package.cpath（loadlib 已移除），并删除不再使用的 module::* 导入；进一步减少原生库搜索面。
- `v2-stable` → `d63e811`（`run72-1165`）。


## 第三十七轮深度审查修复（提交 1167–1172）

- 管理器 DirectInstaller：回读临时文件名改用 UUID，避免 /data/local/tmp 固定名被预置符号链接/文件；增加进程级 AtomicBoolean 单飞，防止退出修补页后重入并发写 boot；回读 dd/truncate/sha256sum 未执行或失败时不再保存 FLASHED_PENDING_REBOOT 或返回成功（fail-closed）。
- 管理器 Modules：uninstall 传 --json 解析状态；UI 卸载失败设置 actionMsg 并 Toast。
- spd：selftest 子系统允许 restarting 作为恢复中（非 critical），gave_up/未知/not_started 仍失败；undeploy --keep-modules 保留 /data/adb/ap/module_configs，仅删 WORKING_DIR 下其它条目。
- 引擎 PatchBase：缓存改为实例成员并含 buffer size，消除 static 跨镜像假命中与竞态；find_func_epilogue_offset 用 64 位做边界/结束地址，防 u32 溢出；patch_jump 在截断前做 int64 ±128MB/4 对齐校验；emit_safe_bl 同样先校验 int64 范围。
- `v2-stable` → `9f2c610`（`run75-1171`）。
- 尚未修：rc virtualize 256B 路径 NUL、restore 槽指令 PC 相对校验、copy_to_user 返回值、正向 aarch64_asm_adr_x、rc cave 失败不重试；spd 安装/卸载跨进程互斥、JSON 卸载提前清配置、SKIPUNZIP/META-INF、restorecon NUL/ENODATA、module_state 提交顺序、auth_log 跨进程锁；管理器 Exporter legacy 半截文件、rootExec 后代持管道线程、输出行截断 JSON。


## 第三十八轮修复（提交 1173–1174）

- 管理器 Exporter legacy（API 26–28）：先写同目录隐藏 `.part`、flush+fsync、校验长度，再用 Files.move(REPLACE_EXISTING, ATOMIC_MOVE) 发布；失败时 finally 删除 .part，不再在最终文件名留下半截产物。
- spd module uninstall --json 不再提前 clear_module_configs/删 module_state；配置清理与 module_state 删除延后到 prune 真正删除模块时执行，undo-uninstall 可恢复配置。
- restorecon：lgetfilecon 截断到首个 NUL；restore_syscon_if_unlabeled 直接读原始 xattr，去尾 NUL 后比较，ENODATA 视为未标注并 lsetfilecon。
- `v2-stable` → `5e05d65`（`run77-1174`）。


## 第三十九轮引擎 rc 修复（提交 1176–1177）

- rc virtualize：strncpy_from_user 返回值达到 PATH_BUF_MAX_COPY（可能未写 NUL）时放弃匹配，避免 strcmp 栈越界读；copy_to_user 返回值非 0 时不再继续；weave 首个 cave 的 build_blob 失败改为记录原因并尝试后续 cave，全部失败时报告 blob generation failed。
- aarch64_asm_adr_x 正向偏移修正：adr 后仅 embed size-4 字节再 bind label，立即数不再多 4；正向 size<4 直接失败。
- `v2-stable` → `860c958`（`run78-1177`）。
- 尚未修：restore 槽实际指令 PC 相对性白名单、其他直接调用 aarch64_asm_b 未做 int64 范围校验（do_execve/filldir/audit/rc 尾跳）、rc copy_to_user 部分写回滚。


## 第四十轮管理器修复（提交 1179）

- ApdClient.Result 新增 truncated；rootExec 的 stdout/stderr 读线程在超过 outputLineLimit 时置位。
- AuthRepository.list 与 ModuleRepository.list 遇到 truncated 直接返回失败，不再把被截断的 JSON 前缀当作有效部分列表（防止授权/模块静默缺失）。
- `v2-stable` → `302bec4`（`run79-1179`）。


## 第四十一轮修复（提交 1181）

- DaemonBootstrap 启动轮询由 startAttempts.coerceIn(1,6)*400ms 改为 coerceIn(8,12)*300ms：BootReceiver 只传 1 次时也至少等待约 2.4s（叠加自检耗时），避免分离守护仍在执行 service 脚本时被误判 FAILED 并提前 destroy 启动器。
- `v2-stable` → `cae2d9d`（`run80-1181`）。


## 第四十二轮修复（提交 1183）

- ApdClient.rootExec 与 runDirect：读取线程 join 超时仍存活时，关闭进程 stdout/stderr 流并 interrupt 线程，再短暂 join，降低后代进程继承管道导致读线程/FD 长期残留；正常输出仍先完整 join，不截断结果。runDirect 同步设置 truncated 之外保持原行为。
- `v2-stable` → `963d2a0`（`run81-1183`）。


## 第四十三轮修复（提交 1185）

- DirectInstaller：写入前先把产物复制到应用 cacheDir 下 UUID 命名的不可变快照（flush+fsync），校验快照长度等于开始读取时的源长度；容量判断、sha256 期望值、root dd if= 与回读 truncate 长度全部基于同一快照，不再对可能被替换/增长的源路径分两次读取。finally 删除快照。
- `v2-stable` → `aa1dbff`（`run82-1185`）。


## 第四十四轮引擎修复（提交 1187–1191）

- PatchBase 新增 hook_insn_relocatable(addr)：读实际 hook 点/restore 槽指令，若为 branch/ret/br/blr/cbz/ldr-literal/adr/adrp/prfm-literal 等 PC 相对指令则拒绝搬运。
- filldir64 root_key_guide/core、compat_filldir root_key_guide/core、audit_log_start 与 rc virtualize openat hook 在组装前调用该检查；失败返回0/不启用，由管线统一 fatal/禁用，不再把 PC 相对指令搬到 cave 错误执行。
- do_execve 也尝试加入同检查，但 engine CI 的 --self-test-doexecve 未输出 DXRESULT 失败；已回退 do_execve 该检查，保留其余 hook 检查。1187/1188 为失败尝试，1189 回退后 engine workflow `51705709486` 成功。do_execve 的 restore 槽 PC 相对校验仍待查清自检失败原因后补回。
- `v2-stable` → `3b68a90`（`run83-1190`）。

## 第四十五轮 boot.img AVB-3 修复与 GhostLock 交接分析（未提交）

- AVB-3 根因：`magiskboot repack` 会把 footer 的 `original_image_size` 重算为 `off.eof - off.header` 并重排 `vbmeta_offset`，`PatchPipeline.checkAvb` 严格要求输入/产物尾部 64B footer 逐字节一致，故在用户镜像上失败。
- boot 流水线改为纯 Kotlin 原地回填：独立的 `BootBackfill` 校验 header v3/v4、`header_size` 1580/1584、4096 page、kernel/ramdisk/signature 边界；`magiskboot unpack -n` 保留原始 kernel 段字节；压缩识别区分 `lz4_lg`/`lz4_legacy` 并识别 `lzma`，`zstd/lzop` 因 magiskboot 无回压编码器在修补前明确失败（AVB-LAYOUT）；未识别压缩魔数时要求 arm64 Image 魔数（0x38 处 `ARM\x64`）存在，避免把未知压缩流直接交给引擎；回压后要求段长不变。`BootBackfill.write` 仅在 `kernel_offset` 处写入等长 kernel（含 `kernel_dtb`）；新增 `verifyKernelSegment` 全量比对产物 kernel 段 == `kernel || 原 kernel_dtb`，T-13 校验所有非 kernel 字节与输入一致，T-12 回读与 AVB-1/2/3 元数据保留校验不变。UI 文案明确 AVB 校验仅证明 footer/vbmeta 元数据原样保留（非 hash descriptor 摘要仍有效），刷入要求设备已解锁/关闭 AVB 验证。
- init_boot：未注入 rc 时直接原样导出原镜像；注入 rc 后 magiskboot repack 产物若 AVB 校验失败，回滚 rc 并原样导出原始 init_boot（`rcReason=avb_repack_mismatch`），不再以不严格 AVB 交付。boot ramdisk 不注入 rc（原地回填链不修改 ramdisk）。
- GhostLock/LSPrivilege 兼容分析（基于 `2c49b0b` 与 `dev` 分支）：SPRoot APK 因带 `libapd.so` 被 `ManagerScanner` 识别为 APatch 类候选；其 root 脚本走 `$KSUD late-load $KMI_ARG` 后轮询 `/proc/modules` 的 `kernelpatch`（dev 分支 RootManager DAEMON_ACK 为 `su`/`/sys/module/kernelsu`，且 launchOnly 无法生成 carrier）。SPRoot 无 kernelpatch.ko，也不应以伪造 `/proc/modules` 或日志标记冒充加载成功。
- spd 新增 `sproot-handoff`（隐藏别名 `late-load`）：在外部临时 root 下校验 uid 0，未完整部署时复用有效现存 key 自动修复，仅全新部署使用兼容 token；已有 key 不可读/非法则报错而不覆盖。`daemon --detach` 就绪确认后才报告启动器确认，输出明确声明「不使用 KernelPatch 模块，root 由 boot 镜像内核补丁提供」；未伪造 GhostLock 成功标记，未修改 v1.1-FROZEN 契约或 root-exec 唯一入口。
- 静态验证：check_kt_syntax/signatures/imports、kt_local_fn_order、check_device_crash_regressions、check_error_codes、check_licenses、check_ci_wiring、check_apd_capabilities --self-test/--verify-vs-source、bash -n verify_artifact.sh 全部通过。`BootBackfillTest`（含 kernel_dtb 损坏负样本）与 `ElfCompressionTest`（lz4_lg/legacy、lzma、拒绝 zstd/lzop 回压、裸 arm64 魔数）直接调用生产 Kotlin 组件，已接入 `sproot-build.yml` 的 `testDebugUnitTest`；`sproot-handoff`/`late-load` 解析测试由 `apd.yml` 的 `cargo test` 执行；A7 仅为 C++ 引擎对照，不代替 Kotlin 测试。按用户要求本机不执行实际编译和测试运行；Gradle、Cargo、真机与 GitHub 构建待工作流执行。
