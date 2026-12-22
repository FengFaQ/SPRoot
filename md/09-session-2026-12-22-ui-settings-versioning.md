# 2026-12-22：首页横幅、设置精简、自动配置与 1000 编号重启

本轮人类要求：恢复首页未修补/管理器版本大横幅；删除授权页与模块页顶部提示；设置页移除 Root 密钥、
原镜像备份、AP 部署/自检、Zygisk 组件、运行引擎自检；内置组件改主题式二级页；卸载 AP 改名卸载 SPRoot；
版本从 `0.1.0-CI` 起每次 APK 构建递增；GitHub 旧提交/构建记录清空，提交与构建使用数字代号。

## 一、代码改动（提交 `1000`，实际 SHA `e8dcab5`）

- 首页：`InactiveStatusCard` 恢复 132dp 大横幅（22sp 状态、管理器/引擎版本、GKI、110dp 图标），
  覆盖未修补/待刷入/失败；InfoCard 顶部新增全宽「管理器版本」大横幅；工作中绿卡保留。
- 授权页：删除全部 TopNotice/actionMsg 顶部提示；列表只剩 KSU 式应用项/空态。
- 模块页：删除 apd 未就绪、列表失败、安装结果、撤销结果等列表上方卡片。
- 设置页重写：只保留主题、内置组件入口、复制/清空日志、清理工作目录、卸载 SPRoot、关于与许可。
  移除 Root 密钥显示/复制/轮换、原镜像备份、AP 部署/卸载状态、Zygisk 组件、引擎自检 UI。
- 内置组件：新增 `BuiltinComponentsPage.kt`（主题式二级页）；显示 NeoZygisk/Mountify 的版本、模块 ID、
  许可、大小、SHA-256、来源、备注、安装状态，支持安装/重装和启停开关。
- 备份功能：删除 `BackupStore.kt` 及修补流水线自动备份调用；内置组件 SHA-256 校验改为本地 MessageDigest。
- 自动配置：`DaemonBootstrap.ensure` 在 `undeployed/no_ap_binary` 时自动调用 `deployApd` 再探测/启动；
  用户不再需要手动部署 AP 守护。PatchPage 不再显示/复制 Root 密钥；Home 不再显示密钥警告。
- 自动认证：用户侧 Root 密钥机制（UI、轮换、复制、备份、提示）全部移除，由管理器首次启动时自动生成、
  自动部署、自动用于 root-exec。**边界：内核侧仍以内部随机凭据校验执行，本轮未改成 KernelSU 式 UID hook。**

## 二、版本与编号

- `app/build.gradle.kts` 基线 `versionName = "0.1.0-CI"`；workflow 传入 `-PversionNameOverride`。
- 新工作流文件 `.github/workflows/sproot-build.yml` 重新起算 `run_number`：
  `run1-1000` 编译版本 **0.1.1-CI**（versionCode 2），下一次 `run2-1001` 应为 0.1.2-CI。
- `run-name: run${{ github.run_number }}-${{ inputs.code || github.event.head_commit.message }}`；
  手动 dispatch 必须传 `code`。
- 提交消息改用数字代号（1000、1001…）；不再写 conventional commit 描述。

## 三、GitHub 清理

- 删除全部旧 Actions runs（400+ 条，含 artifacts）、33 个 Releases、32 个 tags；删除/替换旧工作流文件。
- 本地以 orphan 单提交重建 `main`，force push：根提交消息 `1000`（`e8dcab5`）。
- 清理后旧 native.lock 指向的 artifact 随 run 删除而失效，首次 run1 失败在 Fetch pinned native libs；
  重新 dispatch engine（50956080822）与 apd（50956085724），下载校验后更新 native.lock 全部 run_id/apd sha。
- 最终记录：`run1-1000` success、`ci-static` success、`Release automation` success，`v2-stable` → `e8dcab5`。

## 四、仍需后续

- 若要彻底“删除密钥机制”：需把引擎 do_execve hook 从内嵌随机串比较改为内核校验管理器 UID，
  同时改 apd 无 key 的 root-exec/部署/隐藏 su 目录/rc 模板与引擎报告/验证器；本轮未做，当前是自动托管内部凭据。
- 新 APK 的真机验证（自动部署、自动认证、内置组件页启停）。
