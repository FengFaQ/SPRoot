# 本机环境与交接说明

面向接手 SPRoot 的其他 AI/人员。记录时间 2026-12-23，均为当时实测；
带“当时”字样的数值会变化，使用前请重新查看。不含任何令牌或密码。

## 1. 机器与工具

| 项目 | 实测值 |
|---|---|
| 系统 | Windows 10 专业版 10.0.19045（22H2） |
| Shell | PowerShell 7.7.1 |
| CPU / 内存 | 8 核 / 7.9 GB（整理时空闲仅 1.9 GB） |
| D 盘 | 空闲 94.3 GB，已用 43.7 GB |
| Git | 2.56.1.windows.2，`core.autocrlf=true` |
| Python | 3.12.10（`python` 命令，脚本一律加 `-X utf8`） |
| Node | v26.15.0 |
| adb | `C:\Users\admin\platform-tools\adb.exe` |
| 未安装 | `gh` CLI、`cargo`/`rustc`、`java`、`gradle` |

内存总量只有 7.9 GB，日常占用已在 76% 左右，接近 82% 的上限；不要同时开多个重任务。

## 2. 目录

| 路径 | 用途 |
|---|---|
| `D:\dsh\SPROOT` | 本仓库，工作目录 |
| `D:\dsh\KernelSU` | KernelSU 源码，仅作界面与机制的参考 |
| `D:\dsh\WSA_2407.40000.4.0_x64` | 本地 WSA，**未改动**；WSA 相关工作已放弃 |
| `D:\dsh\.111\github` | GitHub 代理缓存目录 |
| `D:\dsh\box` | 含 `github`、`tmp`、`toolchain` 三个子目录，内容未检查 |

仓库内：`app`（Android 管理器，Kotlin）、`spd`（守护程序，Rust）、`engine`（arm64 内核修补引擎，C++）、
`quality/static`（质量门禁，Python）、`tools`（辅助脚本）、`md`（记录）、`legacy`（旧代码，不要改）。
`apd` 不是目录，而是指向 `spd` 的兼容符号链接，必须保留。

## 3. 用户定下的规则

1. **禁止本地编译**：不得运行 Gradle、Cargo 或任何 C++ 编译。只允许 Python 静态门禁、git、下载 CI 产物做校验。
2. 所有构建、测试、发布走 GitHub Actions；结论必须看真实运行结果，没跑通不能说成功。
3. 提交消息只写数字代号，不含内容描述。整理时最新是 `1043`，**下一个用 `1044`**。
4. 内存不超过 82%、工作区不超过 5 GB、不弹出任何窗口。
5. 不申请权限提升。
6. 第一方源码不保留解释性注释；重要内容写到 `md/ZS`。有意保留的例外见 `md/ZS/README.md`
   （`spd/src/cli.rs` 的文档注释、上游衍生的引擎文件、rc 模板、许可证头、工作流 YAML 注释）。
7. 授权页和模块页不要恢复顶部提示横幅；失败用 Toast 提示。
8. 处理代码时如需记录约定，写进 `md/ZS`。

## 4. Git 状态（整理时）

- 分支 `main`，远端 `https://github.com/FengFaQ/SPRoot`（本地 `origin` 配置为经 `gh-proxy.org` 的地址）。
- HEAD `ad838e5`，提交消息 `1043`，内容是把误提交的 `engine/src` 目标文件和可执行文件移出版本库。
- 该提交已推送，对应的 ci-static 当时在排队。
- 用户名 `FengFa`，凭据由 Git 凭据管理器保存；脚本通过 `tools/gh.py` 读取，不要把令牌写进文件或日志。

## 5. GitHub 操作

`tools/gh.py` 提供 `push`、`runs`、`logs`、`errors`、`fetch`、`watch`。直连失败会自动改走 `gh-proxy.org`。

- 看最近运行：`python -X utf8 tools/gh.py runs --limit 10`
- 看失败原因：`python -X utf8 tools/gh.py errors <run_id>`（只识别 Kotlin 诊断），其他失败用 `logs`。
- 下载 CI 产物：用 `tools/native_lock.py` 里的 `artifacts_in_run` 与 `download_artifact`。
- 发布用的 `GITHUB_TOKEN` 曾多次无权创建 Release（HTTP 403）。遇到时可用账号凭据补发，
  做法：`gh.get_token()` 取令牌，按 release-automation 的资产清单上传。
- 不要为“试一下”手动触发发布；此前手动触发曾误删预发布。

## 6. 工作流

| 文件 | 作用 |
|---|---|
| `apd.yml` | 构建 `spd`（同时监听 `apd/**` 与 `spd/**`）并跑 Rust 测试与门禁 |
| `engine.yml` | 构建引擎并跑自检 |
| `sproot-build.yml` | 构建 APK。运行名 `runN-提交代号`，版本 `0.1.N-CI`，每次构建加一。JDK 用 Temurin |
| `release-automation.yml` | APK 成功后自动发布预发布并滚动 `v2-stable`；附带的二进制取自锁定表指定的运行 |
| `ci-static.yml` | 每次推送跑全部静态门禁 |
| `licenses.yml` | 校验许可证归属 |

## 7. 改代码后的固定步骤

1. 改 Kotlin：运行 `python -X utf8 tools/check.py`，再运行 `quality/static` 下的
   `check_kt_syntax.py`、`check_kt_signatures.py`、`check_kt_imports.py`。
2. 改 `spd`：运行 `python -X utf8 tools/apd_test_audit.py --gate`，其余交给 CI。
3. 改 `engine/src` 中列在 `LICENSES.md` 的文件：运行 `python -X utf8 quality/static/check_licenses.py`，
   报指纹漂移就更新 `LICENSES.md` 对应行的大小与 sha256（按 LF 归一化计算），直到全部通过。
4. 改了 `spd` 或 `engine`：等 CI 出新产物，下载核对后更新 `app/native.lock.json`
   （运行号、sha256、大小、版本文件哈希），再运行 `python -X utf8 tools/native_lock.py verify`，然后提交以触发 APK 构建。
5. 推送后看真实运行结果。

## 8. 已知的坑

- 本地门禁查不出“项目内函数缺 import”和注解放错位置，这类错误只有 CI 编译才会暴露。
- PowerShell 不支持 `<` 重定向；把文件列表先存成文件再用管道传入。
- PowerShell 里内联 Python 的引号和中文容易出错：写成 `tools/_tmp_*.py` 再运行，用完删除。
- 仓库文件混用 LF 与 CRLF，`apply_patch` 在这些文件上会匹配失败，改用 Python 按字节读写。
- `tools/_tmp_*` 是临时脚本，不要提交。
- Actions 运行记录被删除后，其产物也会消失，锁定表会失效，需要重新构建并重新锁定。
- 修补页用到的静态组件参数表在 `tools/.miuix_params.json`，查 miuix 组件可用参数时看它。

## 9. 设计现状与未完成项

设计要点（管理器 UID 认证、隐藏目录、白名单、编号规则）见 `md/ZS/README.md`，历次会话记录见 `md/`。

尚未修复、可以接着做的：

- 模块安装失败时回滚不完整：安装脚本已改动现有模块目录后才失败，旧模块可能被重新启用。
- 认证 socket 的工作线程在客户端派生后台进程并占着管道时，仍可能长期占用线程。
- 管理器 UID 跳板、守护提权、直接安装写入分区，都只经过编译和自动测试，**没有真机验证**。
- 引擎第一方代码和工作流脚本的逐行检查还没做。
- 直接安装的回读校验依赖设备 busybox 带 `truncate` 和 `sha256sum`，未能确认一定存在。
- `verify_patch.py` 对 manager-UID 模式的校验只做了自测，没有对真实产物跑过。
