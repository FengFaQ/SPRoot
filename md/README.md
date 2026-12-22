# SPRoot 工作说明文档（`md/`）

这个目录存放**面向人的工作说明**，与 `docs/`（设计/契约/规格）分工不同：

| 目录 | 内容 | 读者 |
|---|---|---|
| `docs/` | 方案、契约（v1.1-FROZEN）、UI 规格、测试方案、研究分析 | 接手开发的人，需要知道「应该怎么做」 |
| **`md/`** | **某一轮实际做了什么、为什么这么做、怎么验证的、踩了什么坑** | 想知道「发生过什么」的人 |
| `quality/static/` | 可执行的质量门禁（Python，无第三方依赖） | CI 与提交前自检 |
| `tools/` | 本地辅助工具（Kotlin/miuix 解析、GitHub API、apd 审计） | 开发者 |

一句话区别：`docs/` 是**规范**，`md/` 是**记录**。规范改了要改 `docs/`，过程改了写 `md/`。

## 索引

| 文件 | 内容 |
|---|---|
| [01-session-2026-12-10.md](01-session-2026-12-10.md) | 2026-12-10 这一轮的全部 14 个提交：做了什么、改动量、CI 结果 |
| [02-builtin-components.md](02-builtin-components.md) | 内置组件安装流程（B 步）：从 assets 到模块装好，含 `APATCH_VER_CODE` 的 bug 修正 |
| [03-quality-gates.md](03-quality-gates.md) | 质量门禁体系：14 个 Python 门禁各自的职责、自检、以及「自检必须进 CI」这条规则 |
| [04-reboot-menu.md](04-reboot-menu.md) | 主页顶栏重启菜单：KSU `RebootListPopupMiuix` 的移植，以及刻意不做的两项 |
| [05-lessons.md](05-lessons.md) | 这一轮总结出的「静默失效」家族与判据清单 |
| [06-verification.md](06-verification.md) | 验证记录：每一类验证怎么跑、当前输出、CI run 号 |
| [07-session-2026-12-21.md](07-session-2026-12-21.md) | 继续对齐 KSU 授权/模块/主页；补全交互式 Root 询问（apd + 管理器）；修 artifact 过期与 release 浅克隆 |
| [08-session-2026-12-21-whitelist-audit.md](08-session-2026-12-21-whitelist-audit.md) | 改为严格白名单（默认 deny、仅手动 allow）；管理器/守护/引擎/修补链安全审查修复与最终 APK |
| [09-session-2026-12-22-ui-settings-versioning.md](09-session-2026-12-22-ui-settings-versioning.md) | 首页横幅、设置精简/内置组件页、自动配置与自动认证托管、0.1.x-CI 版本与 runN-code 编号、清理 GitHub 历史 |

## 怎么读

- 想知道**代码里为什么有某个奇怪写法** → 先看 [05-lessons.md](05-lessons.md)，多数「奇怪」都是踩过的坑。
- 想接着往下做 → 看 `docs/ARCHIVE-2026-11-10.md` §6 待办表（唯一进度来源）与 §9 接手指南。
- 想验证当前状态 → 按 [06-verification.md](06-verification.md) 里的命令逐条跑。

## 本仓库的两条铁律（贯穿所有文档）

1. **失败必须可见，不得假成功。** 报告里「绿」和「从没跑过」不能长得一样。这一轮修的多数问题都是这一条的违反：门禁自己假绿、单测从没被编译、清单与代码漂移无人对账。
2. **本机不编译。** 一切 Gradle / Cargo 构建只走 GitHub Actions（`apk.yml` / `apd.yml` / `engine.yml`）。本机只跑 Python 静态门禁。原因见 `docs/NEW-DOC-04-客户端方案.md` §10 与本仓库的历史事故记录。
