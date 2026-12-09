# SPRoot 静态检查工具

本机**禁止编译**（见项目规则），所有 Gradle 构建只走 GitHub Actions。
因此编译错误的早期拦截依赖这里的纯 Python 静态检查——它们不启动 JVM、不占内存，
只读文本，秒级完成。

## 脚本

| 脚本 | 作用 | 何时跑 |
| --- | --- | --- |
| `ktlib.py` | 公共库：UTF-8 读写、Kotlin 文件遍历、符号解析、禁用符号表 | 被其它脚本 import |
| `kt_audit.py` | 三项硬检查：禁用符号 / 工程内 import 可解析 / miuix 图标名存在 | 每次改完 UI 代码 |
| `miuix_params.py` | 从 miuix AAR 的 Kotlin metadata 提取**真实参数名**，校验具名参数调用 | 每次调用 miuix composable 后 |
| `kt_api_args.py` | KSU ↔ SPRoot 具名参数差集（找出 SPRoot 独有的可疑参数） | 移植新页面时 |

## 用法

```bash
# 全量自检（推荐在每次提交前跑）
python tools/kt_audit.py
python tools/miuix_params.py

# 只看某一类问题
python tools/kt_audit.py --only icon
python tools/miuix_params.py --fn GlassTopAppBar

# 重建 miuix 参数名缓存（仅当升级 miuix 版本后需要）
python tools/miuix_params.py --extract
```

## 为什么需要 `miuix_params.py`

Kotlin 的具名参数在 JVM 字节码里**丢失**（`javap` 只能看到类型），
但 miuix 的 `@Metadata` 注解保留了完整的 `C(Foo)N(param1,param2,...)` 签名表。
本脚本直接读这段元数据，因此能给出「`GlassDropdownPreference` 的参数叫
`onSelectedIndexChange` 而不是 `onValueChange`」这种编译期才会暴露的错误。

提取结果缓存到 `tools/.miuix_params.json`（已 gitignore，可随时重建）。

## 环境

- Python 3.12（`C:\Users\admin\AppData\Local\Programs\Python\Python312\python.exe`）
- 提取参数名时需要 JDK（`D:\dsh\.111\toolchain\jdk\jdk-21.0.13.1+2`）跑一次 `javap`
- 输出中文需要 `$env:PYTHONIOENCODING='utf-8'` 或 `python -X utf8`
