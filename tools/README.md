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
| `kt_missing_imports.py` | 近似 `Unresolved reference` 检查 | 新增/删除 import 后 |
| `kt_api_args.py` | KSU ↔ SPRoot 同名函数具名参数差集 | 移植新页面时 |
| `check.py` | 一键跑上面全部（`--fast` 跳过 miuix_params） | **提交前必跑** |

### 仓库 / CI（需要网络 + token）

| 脚本 | 作用 |
| --- | --- |
| `gh.py` | `push` / `fetch` / `runs` / `watch` / `logs`。用凭据管理器里的 github.com token，避开 gh-proxy 的交互式凭据死锁 |
| `native_lock.py` | `list` / `verify` / `repin`：核对 `app/native.lock.json` 的 artifact 是否还在、sha256 是否漂移、run_id 是否指错 |
| `net_probe.py` | DNS → TCP → TLS → HTTP 四层连通性探测，区分链路故障层级 |
| `license_crlf_probe.py` | 区分 `check_licenses` 报的「CRLF 检出差异」与「真实上游漂移」 |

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

# 只查单个 miuix 函数的真实形参
python tools/miuix_params.py --fn GlassTopAppBar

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

## 环境

- Python 3.12（`C:\Users\admin\AppData\Local\Programs\Python\Python312\python.exe`）
- 中文输出需 `$env:PYTHONIOENCODING='utf-8'` 或加 `python -X utf8`
- `miuix_params.py --extract` 额外需要 JDK：`D:\dsh\.111\toolchain\jdk\jdk-21.0.13.1+2`
- miuix API 全量转储（供人工 grep）在 `D:\dsh\.111\tmp\miuix-api.txt`
