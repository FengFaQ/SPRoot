.github/workflows/apd.yml: # SPRoot AP binary (apd/, Rust) CI — v2 layout.
.github/workflows/apd.yml: #
.github/workflows/apd.yml: # Project rule: NO local cross-compilation; every arm64 artifact is built here
.github/workflows/apd.yml: # on GitHub Actions. Locally only `cargo check` is allowed as a fast syntax gate
.github/workflows/apd.yml: # (never a deliverable, never an arm64 binary).
.github/workflows/apd.yml: #
.github/workflows/apd.yml: # Produces dist/libapd.so (aarch64 PIE executable; packaged into the APK's
.github/workflows/apd.yml: # jniLibs/arm64-v8a and executed from nativeLibraryDir), asserts the ELF header
.github/workflows/apd.yml: # is EM_AARCH64 + ET_DYN, and uploads artifact + sha256.
.github/workflows/apd.yml: # 能力门禁脚本本身改动必须触发重跑：否则把门禁改坏（或改强）不会有任何
.github/workflows/apd.yml: # 反馈，正是「门禁形同虚设」的成因之一。
.github/workflows/apd.yml: # 同理：单测可跑性门禁（tools/apd_test_audit.py）也是本工作流的硬门禁，
.github/workflows/apd.yml: # 但它住在 tools/ 而不是 quality/static/，所以 check_ci_wiring.py 的 WIRE-1
.github/workflows/apd.yml: # 扫不到它 —— 必须在这里手工接线，否则改了门禁本身不会重跑。
.github/workflows/apd.yml: # Rust toolchain + cross target (edition 2024 needs a recent stable).
.github/workflows/apd.yml: # Android NDK provides the clang linker + sysroot for the target.
.github/workflows/apd.yml: # Fast syntax gate on the host first, so a typo fails in seconds.
.github/workflows/apd.yml: # `cargo check` only type-checks the lib and bin targets. `#[cfg(test)]
.github/workflows/apd.yml: # mod tests` and `apd/tests/*.rs` are NOT in that set, so before this step
.github/workflows/apd.yml: # existed the suite had never been compiled by CI, let alone run: 138
.github/workflows/apd.yml: # tests whose only witness was the author's machine, after which they
.github/workflows/apd.yml: # survived on the assumption that nobody touched them. A green report and
.github/workflows/apd.yml: # a suite that never ran are indistinguishable — which is exactly the
.github/workflows/apd.yml: # silent failure mode this repo treats as the worst kind.
.github/workflows/apd.yml: #
.github/workflows/apd.yml: # These run on the Linux host (not the android target) because 137 of the
.github/workflows/apd.yml: # 138 are pure logic — pure functions, temp-dir scratch, in-memory IO. The
.github/workflows/apd.yml: # one exception, `avb_probe_works_on_a_real_block_device`, skips loudly
.github/workflows/apd.yml: # when there is no /dev/loop*, so it degrades to "not covered" rather than
.github/workflows/apd.yml: # "green". `tools/apd_test_audit.py` re-derives that split from source.
.github/workflows/apd.yml: # `cargo test` green only proves "whatever is in the suite ran". It says
.github/workflows/apd.yml: # nothing about whether the suite still covers what it claims: a test that
.github/workflows/apd.yml: # quietly starts touching the device turns red (good), but a test *deleted*
.github/workflows/apd.yml: # or *degraded to a SKIP-everything* stub turns the report greener while
.github/workflows/apd.yml: # covering less. The gate below pins the split between "runs on host" and
.github/workflows/apd.yml: # "cannot run on host" in BOTH directions: a new device-dependent test that
.github/workflows/apd.yml: # is not registered fails the gate, and a registered entry that no longer
.github/workflows/apd.yml: # is device-dependent also fails it. Self-test first, so the gate itself is
.github/workflows/apd.yml: # never silently a no-op.
.github/workflows/apd.yml: # `defaults.run.working-directory` is `apd`, hence the `../` paths and the
.github/workflows/apd.yml: # explicit `--root ..` (the gate resolves `apd/src` from the repo root, and
.github/workflows/apd.yml: # would otherwise look for `apd/apd/src` and report "0 tests").
.github/workflows/apd.yml: # License-clean build path: prop-rs/prop-rs-android have an UNKNOWN license
.github/workflows/apd.yml: # (release blocker for AGPL-3.0) and are behind the `resetprop` feature.
.github/workflows/apd.yml: # This step proves a build without that feature keeps compiling, so a
.github/workflows/apd.yml: # license-clean artifact can always be produced.
.github/workflows/apd.yml: # Real deliverable: cross-compiled release binary for arm64 Android.
.github/workflows/apd.yml: # ELF assertion: ELFCLASS64 + little-endian + ET_DYN (PIE) + EM_AARCH64.
.github/workflows/apd.yml: # ────────────────────────────────────────────────────────────────────
.github/workflows/apd.yml: # Feature-presence gate: the size work (P1 dep removal + P2 opt-level=z)
.github/workflows/apd.yml: # must never silently drop a capability.
.github/workflows/apd.yml: #
.github/workflows/apd.yml: # 已废弃的旧写法（务必不要恢复）：对 dist/libapd.so 做 `grep -aq -- "<marker>"`。
.github/workflows/apd.yml: # 两个方向都实测失效：
.github/workflows/apd.yml: #   ① **假绿**：`grep -a` 只要字节序列出现过一次就算过。从 apd/src/cli.rs
.github/workflows/apd.yml: #      删掉 `Undeploy`（enum variant + dispatch arm）后重新交叉编译，
.github/workflows/apd.yml: #      `grep -aq undeploy` 仍然 PASS —— 命中的是 selftest 的状态串
.github/workflows/apd.yml: #      `"undeployed"`，与子命令无关。功能删除完全检测不到。
.github/workflows/apd.yml: #   ② **假红**：旧 markers 里的 `vbmeta_untouched` 在当前源码里已不存在
.github/workflows/apd.yml: #      （AVB 改成实测三态 avb_ok/avb_no_footer/avb_unobservable，旧字面量
.github/workflows/apd.yml: #      只剩注释 + #[cfg(test)]，不进 release 二进制）→ 门禁在**正确代码**
.github/workflows/apd.yml: #      上必然红。假红会和假绿一样让人放弃门禁。
.github/workflows/apd.yml: #
.github/workflows/apd.yml: # 新判据（见 quality/static/check_apd_capabilities.py）：
.github/workflows/apd.yml: #   L1 CLI about 契约：14 个子命令的 clap doc-comment 文本必须在场
.github/workflows/apd.yml: #      （strip 前后都在；删掉子命令 → 其 about 消失 → 变红）；
.github/workflows/apd.yml: #   L2 能力代号组：AVB 三态必须**三个同时**在场（只留一个 = 三态被削平）；
.github/workflows/apd.yml: #   L3 过期字面量不得复活（vbmeta_untouched 出现即红）；
.github/workflows/apd.yml: #   + --verify-vs-source：门禁内嵌契约必须与 apd/src/cli.rs 事实一致，
.github/workflows/apd.yml: #      从机制上杜绝「门禁与代码脱节」这类事故。
.github/workflows/apd.yml: # Per-commit artifact (immutable, keeps history in the UI).
.github/workflows/apd.yml: # BUG-QA-13：14 天 → 90 天（与下方 -latest 同步）。release.yml 的
.github/workflows/apd.yml: # fetch_artifact 按 head_sha 检索本 artifact；native.lock.json 也可能
.github/workflows/apd.yml: # 锁定 per-commit run_id —— 14 天过期会让锁定它的构建突然无源可下。
.github/workflows/apd.yml: # Fixed-name artifact for the app CI: stable download path + manifest.
.github/workflows/apd.yml: # Client usage: gh run download -n apd-aarch64-latest -R FengFaQ/SPRoot
.github/workflows/apd.yml: # BUG-QA-13：retention 14 天 → 90 天。app/native.lock.json 的 apd 段锁定
.github/workflows/apd.yml: # 的是本 artifact 的 run_id；14 天后 artifact 过期，APK CI 从第 15 天起
.github/workflows/apd.yml: # 必红（上游 apd 没发新版时尤其如此），团队会被迫手改 lock 绕过。90 天
.github/workflows/apd.yml: # 覆盖 lock 表平均升级周期；到期前 lock 必须已随 apd 升级换 run。
.github/workflows/ci-static.yml: # SPRoot 静态质量门禁（D7）
.github/workflows/ci-static.yml: #
.github/workflows/ci-static.yml: # 目的：v2 每次 push 都跑 quality/static/ 下的静态检查脚本（与 apk/apd/engine/licenses/release
.github/workflows/ci-static.yml: # 五个工作流不重复：本工作流只做「源码静态一致性」，不构建任何产物、不下载 artifact）：
.github/workflows/ci-static.yml: #   - check_licenses.py    许可标注漂移（LIC-DRIFT）；sha256 比对同时接受原始字节与
.github/workflows/ci-static.yml: #                           CRLF→LF 归一化字节（否则 Windows 检出必假红、CI 全绿），
.github/workflows/ci-static.yml: #                           --self-test 用 LF/CRLF 两种检出 + 篡改/缺 LICENSE 负样本证明
.github/workflows/ci-static.yml: #   - check_error_codes.py 错误码表一致性（docs §6.1 ↔ Models.kt/ApdClient.kt）
.github/workflows/ci-static.yml: #   - verify_patch.py --help   修补产物校验脚本 argparse 契约可用
.github/workflows/ci-static.yml: #   - verify_patch.py --self-test  合成夹具自检：V1~V7/BI/RB 每条断言都必须在
.github/workflows/ci-static.yml: #                               「已知坏样本」上 FAIL、在「已知好样本」上 PASS，
.github/workflows/ci-static.yml: #                               任一断言退化成永远 PASS → 本工作流红（AVB-3 空断言防线）
.github/workflows/ci-static.yml: #   - check_kt_syntax.py     Kotlin 字符串/三引号/括号配对 + 嵌套双引号（推前自检 #1）
.github/workflows/ci-static.yml: #   - check_kt_signatures.py Kotlin 具名参数 vs 函数定义签名（推前自检 #2）
.github/workflows/ci-static.yml: #   - check_kt_imports.py    Kotlin 跨包缺 import（推前自检 #3）
.github/workflows/ci-static.yml: #   - check_builtin_assets.py 内置模块物料校验（清单 ↔ 磁盘 ↔ Kotlin 表 三方一致，可复现防漂移）
.github/workflows/ci-static.yml: #   - check_module_json_schema.py `apd module list --json` 字段集三方对齐
.github/workflows/ci-static.yml: #                               （apd emit ↔ 文档 §3.1.1 ↔ 客户端 fromMap）
.github/workflows/ci-static.yml: # 三个 check_kt_* 的背景：连发两次「CI 才暴露的低级编译错误」后固化的本地自检，
.github/workflows/ci-static.yml: # 现在作为门禁拦住**所有**改 app/ 的提交（不只靠人记得跑）。
.github/workflows/ci-static.yml: #
.github/workflows/ci-static.yml: # 约定：三个脚本**必须存在且必须跑通**（缺失或退出码 != 0 → 本工作流红）。
.github/workflows/ci-static.yml: # V1~V7 / BI / RB 共 400+ 行断言需要 --in/--out/--report 才会执行；只跑 --help
.github/workflows/ci-static.yml: # 等于从未验证过任何一条真实断言（AVB-3 空断言事故的同类风险）。
.github/workflows/ci-static.yml: # --self-test 用内存合成夹具把每条断言跑「正样本必须 PASS + 负样本必须变红」，
.github/workflows/ci-static.yml: # 任一断言退化成永远 PASS → 本步骤红。这是硬门禁，不可降级为 warn。
.github/workflows/engine.yml: # engine.yml — SPRoot SK 修补引擎 arm64 交叉编译与产物断言
.github/workflows/engine.yml: #
.github/workflows/engine.yml: # 依据：docs/NEW-DOC-02-修补引擎本地化方案.md §5
.github/workflows/engine.yml: # 目的：根治旧链路「宿主 x86-64 ELF 冒充 Android 产物」的病根（见 NEW-DOC-03）。
.github/workflows/engine.yml: #       本工作流是引擎产物的**唯一合法来源**：本地不产出交付物，产物一律从 CI artifacts 取。
.github/workflows/engine.yml: #
.github/workflows/engine.yml: # 产物：
.github/workflows/engine.yml: #   skroot-engine-arm64/libskrootpatch.so       静态可执行（ELF ET_EXEC，AArch64）
.github/workflows/engine.yml: #   skroot-engine-arm64/libskpatchjni.so        共享库 + JNI（AArch64，仅依赖系统 libc/libm/libdl）
.github/workflows/engine.yml: #   skroot-engine-arm64/SHA256SUMS
.github/workflows/engine.yml: #
.github/workflows/engine.yml: # 断言（任一失败即红）：
.github/workflows/engine.yml: #   1) file 显示 ARM aarch64
.github/workflows/engine.yml: #   2) readelf -h e_machine = AArch64（0xB7）
.github/workflows/engine.yml: #   3) 可执行形态无 PT_INTERP、无 NEEDED（静态，不依赖宿主 glibc）
.github/workflows/engine.yml: #   4) PT_TLS p_align = 0x40（API<29 编出会 p_align=8 → bionic 启动 abort，实测见文档 §3.2）
.github/workflows/engine.yml: #   5) qemu-user 执行契约：--help rc=0、缺参数 rc=101(E_USAGE)、输入不存在 rc=102(E_INPUT)、
.github/workflows/engine.yml: #      rc!=0 时不得产出 --out（C1 §3 失败不落盘铁律）
.github/workflows/engine.yml: #   6) 若仓库内存在 samples/meizu21/boot.img：跑通 unpack→patch→repack 全链并核对
.github/workflows/engine.yml: #      kernel sha256（回归真实内核，防止引擎改动打穿实机）
.github/workflows/engine.yml: # ubuntu-latest 的默认源里没有 qemu-user-static 包名（run 42486267958 报
.github/workflows/engine.yml: # "Package 'qemu-user-static' has no installation candidate"）。按序尝试：
.github/workflows/engine.yml: #   1) qemu-user（含 qemu-aarch64，静态产物无需 -L sysroot）
.github/workflows/engine.yml: #   2) qemu-user-static
.github/workflows/engine.yml: #   3) multiarch 预编译静态 qemu-aarch64-static
.github/workflows/engine.yml: #
.github/workflows/engine.yml: # BUG-QA-5（2026-11-12 审计）：旧版本步 continue-on-error: true —— 对
.github/workflows/engine.yml: # 「apt 源暂时故障」与「真没有 qemu」不做区分，apt 故障时契约自检整代
.github/workflows/engine.yml: # 静默 SKIP 而 CI 全绿（正是"门禁存在但没执行"的事故形态）。现改为
.github/workflows/engine.yml: # **无 continue-on-error**：三层 fallback 最后必须 `command -v` 成功，
.github/workflows/engine.yml: # 否则 exit 1 显式红。理由：qemu 是本 workflow 唯一能抓"修补成功但
.github/workflows/engine.yml: # 内核跑飞"的运行时契约环节（ELF 断言只比头、asm oracle 只比字节），
.github/workflows/engine.yml: # 它的缺失应当红得可见，而不是被 continue-on-error 吞成静默跳过。
.github/workflows/engine.yml: # 若确需在无 qemu 环境跑（极端情况），契约步会写 qemu_contract=SKIPPED
.github/workflows/engine.yml: # 到 step summary（见下一步），人工可审计——但安装失败本身仍然红。
.github/workflows/engine.yml: # 这些隐藏自检源码注释写着「CI 每次必跑」，但此前 workflow 从未调用它们。
.github/workflows/engine.yml: # 现在逐项真实执行并断言各自的 RESULT 行；qemu 缺席时 contract 步已显式 SKIPPED，
.github/workflows/engine.yml: # 末尾 sentinel 会把 qemu_contract=SKIPPED 标成红/告警，不会静默当绿。
.github/workflows/engine.yml: # 客户端类：me.sproot.patch.NativeEngine（object，@JvmStatic external fun）
.github/workflows/engine.yml: # → JNI 符号必须严格为 Java_me_sproot_patch_NativeEngine_<method>
.github/workflows/engine.yml: # 防止 asmjit 版本/参数变化导致跳板字节悄悄改变（修补"成功"但内核跑飞）
.github/workflows/engine.yml: # 强判据：repack 后回读 kernel 段 sha256 必须 == patch 输出 sha256（不是只比长度）。
.github/workflows/engine.yml: # verify_artifact.sh 的 A7 段用合成 boot.img 覆盖这条回归；此处断言其 PASS 文本。
.github/workflows/engine.yml: # 为什么 busybox 也在这里取：`apd deploy` 第 3 步把 nativeLibraryDir 里的
.github/workflows/engine.yml: # libbusybox.so 装成 /data/adb/ap/bin/busybox，而 busybox 是**所有模块脚本的
.github/workflows/engine.yml: # 唯一解释器**（apd/src/module.rs:207 `Command::new(assets::BUSYBOX_PATH)`，
.github/workflows/engine.yml: # apd/src/assets.rs 里 BUSYBOX_PATH 只 chmod、不安装）。全仓此前从未打包它
.github/workflows/engine.yml: # → 真机上 deploy 会在 find_component("busybox") 处 bail，module install 也
.github/workflows/engine.yml: # 一律失败。这里复用同一份已断言 sha256 的 Magisk APK 取 libbusybox.so，
.github/workflows/engine.yml: # 保证「引擎产物 / 打包工具 / 模块解释器」三者同源同哈希。
.github/workflows/engine.yml: #
.github/workflows/engine.yml: # 这**不是**我们编译的代码，是 upstream 预编译的静态 ELF（无 PT_INTERP、
.github/workflows/engine.yml: # 无 DT_NEEDED，e_machine=183），所以放进本 workflow 的 artifact 而非
.github/workflows/engine.yml: # 另开工作流：一次 run、一条 sha 断言链、一个来源可追。
.github/workflows/engine.yml: # busybox 单独成一个 artifact，而不是塞进 magiskboot-arm64：
.github/workflows/engine.yml: # app/native.lock.json 按「组件 → artifact 名 + file」精确定位，二者合并会
.github/workflows/engine.yml: # 让 magiskboot 段的锁语义变浑（谁改了 busybox 都要重钉 magiskboot 的 run）。
.github/workflows/engine.yml: # BUG-QA-5 哨兵步：契约自检 SKIPPED 必须在 job 结论里显式可见。
.github/workflows/engine.yml: # 选择「success + summary 供人审」而非「连续 SKIP 即红」：SKIPPED 的根因
.github/workflows/engine.yml: # 已被上一步的显式 exit 1 挡住（三层 fallback 失败 = job 红），能走到
.github/workflows/engine.yml: # 这里的 SKIPPED 只剩"安装成功但 command -v 意外为空"的罕见态，红整套
.github/workflows/engine.yml: # 构建的代价（阻断 artifact 产出、阻塞 APK/release 链）与其信息量不成
.github/workflows/engine.yml: # 比例；summary + warning 足以让人审发现并追溯。若未来 SKIPPED 连续
.github/workflows/engine.yml: # 出现，应优先修环境而不是把门禁改红。
.github/workflows/licenses.yml: # 目的：`engine/src` 里的 15 个 patch 文件是 SKRoot 上游 proprietary 内容的逐字节副本。
.github/workflows/licenses.yml: # 一旦被改动，LICENSES.md 的「完全相同」标注即成为错误陈述（法律风险）。
.github/workflows/licenses.yml: # 本工作流在每次 push 时校验许可文件存在性 + 上游文件 sha256 指纹未漂移。
.github/workflows/release-automation.yml: # SPRoot 发布自动化
.github/workflows/release-automation.yml: #
.github/workflows/release-automation.yml: # 双轨制（2026-11-13 重构，替代旧 release-gate 的人工发布模式）：
.github/workflows/release-automation.yml: #
.github/workflows/release-automation.yml: #   job 1  pre-release —— 每次成功构建后自动创建 pre-release：
.github/workflows/release-automation.yml: #     - tag: pre-<short-sha>
.github/workflows/release-automation.yml: #     - 标记 pre-release，changelog（更新日志）只写在 pre 里
.github/workflows/release-automation.yml: #     - 附件：APK / skroot-patch / libskrootpatch.so / magiskboot / apd / 校验和
.github/workflows/release-automation.yml: #
.github/workflows/release-automation.yml: #   job 2  rolling-stable —— 把"正式版"指向最新：
.github/workflows/release-automation.yml: #     - tag: v2-stable（固定 tag，强制移动到最新成功构建的 commit）
.github/workflows/release-automation.yml: #     - **不含 changelog**（更新日志只在 pre），正文只写"指向 pre-<sha>"
.github/workflows/release-automation.yml: #     - 标记 pre-release=false（GitHub 把它排在 Releases 顶部的 Latest 位置）
.github/workflows/release-automation.yml: #     - 用户语义："正式版始终指向最新构建"
.github/workflows/release-automation.yml: #
.github/workflows/release-automation.yml: # 门禁：本工作流只做基本完整性断言（LIC 存在、APK AArch64、无 x86-64 混入），
.github/workflows/release-automation.yml: #       保留旧 release-gate 的 LIC/ARCH/VER 精神但精简；engine 再许可确认门禁
.github/workflows/release-automation.yml: #       按用户决定（2026-11-13）对 pre 与 stable 均**免除**。
.github/workflows/release-automation.yml: #
.github/workflows/release-automation.yml: # 触发：push 到 main（本工作流所在分支）成功跑完 build 链后自动执行；
.github/workflows/release-automation.yml: #       也可手动触发（跳过等待构建，直接聚合最新可用 artifacts）。
.github/workflows/release-automation.yml: # 必须取完整历史：workflow_run 的目标可能是"刚完成构建、但 main 已前进"的
.github/workflows/release-automation.yml: # 上一个 commit。fetch-depth: 1 时该对象不在本地，git tag -f 会报
.github/workflows/release-automation.yml: # nonexistent object（2026-12-21 run 50734691281 真实失败）。
.github/workflows/sproot-build.yml: # rc 自启模板从 apd/assets 现拷（apd/assets/init.sproot.rc），
.github/workflows/sproot-build.yml: # 不纳入触发路径会导致模板更新后 APK 不重建、静默发出旧模板。
.github/workflows/sproot-build.yml: # 门禁脚本本身改动必须触发重跑（见 apd.yml 同款说明）
.github/workflows/sproot-build.yml: # 载荷总门禁（T1/T2/T6 静态部分）。LICENSES.md:108 与
.github/workflows/sproot-build.yml: # docs/NEW-DOC-06:290/291/306/343 一直把它当作已落地门禁引用，但该文件
.github/workflows/sproot-build.yml: # 此前**从未存在** —— 文档承诺的门禁是空的。此处补实现并真正执行。
.github/workflows/sproot-build.yml: # 断言：native 齐全 + 仅 arm64-v8a + AArch64/许可全文/随包 rc 结构/
.github/workflows/sproot-build.yml: #      版本一致性/作废旧名/sha256 锁定/内置组件随包（见脚本 docstring）。
.github/workflows/sproot-build.yml: # 先跑 --self-test 证明每条断言都能在合成坏 APK 上变红，再校验真 APK。
.github/workflows/sproot-build.yml: # ---------------------------------------------------------------------------
.github/workflows/sproot-build.yml: # 自动发布：v2 每次构建成功即把 APK 推到 GitHub Releases（滚动 release）
.github/workflows/sproot-build.yml: #
.github/workflows/sproot-build.yml: # - tag 固定 `v2-latest`，标记 prerelease（这是"最新自动构建"，不是稳定版）
.github/workflows/sproot-build.yml: # - 每次上传 <sha7> 固定副本 + 覆盖 latest 副本 + SHA256SUMS
.github/workflows/sproot-build.yml: # - 只保留最近 10 个历史副本，避免 asset 无限膨胀
.github/workflows/sproot-build.yml: # - 任何一步失败即 job 红：发布是最后一公里，不允许静默
.github/workflows/sproot-build.yml: # ---------------------------------------------------------------------------
