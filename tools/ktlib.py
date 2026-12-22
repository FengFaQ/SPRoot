"""SPRoot Kotlin 工程通用工具库。

所有脚本共用，避免重复实现文件遍历 / UTF-8 读写 / 路径归一。

设计约束（本仓库特有）：
- 本机 PowerShell 5.1 重写 UTF-8 中文文件会产生乱码，因此文本改动一律走 Python。
- 读文件强制 UTF-8（不吞 BOM），写文件强制 UTF-8 无 BOM + LF 保留原换行。
"""

from __future__ import annotations

import re
import sys
from dataclasses import dataclass
from pathlib import Path

UI_ROOT = Path("app/src/main/java/com/sproot/manager/ui")
SRC_ROOT = Path("app/src/main/java")
MIIX_API = Path(r"D:\dsh\.111\tmp\miuix-api.txt")

# 由 Gradle 生成、源码树里没有声明的符号
GENERATED_SYMBOLS = {"BuildConfig", "R"}

# 复刻 KSU 时禁止出现的符号（本地缓存缺失或已废弃）
FORBIDDEN_SYMBOLS = {
    "androidx.compose.material3.": "本地 Gradle 缓存无 material3，禁止引入",
    "androidx.compose.material.icons.": "本地缓存无 material-icons，改用 MiuixIcons.Symbol",
    "me.zhanghai.android.appiconloader": "appiconloader 未缓存",
    "com.caverock.androidsvg": "androidsvg 未缓存",
    "me.weishu.kernelsu": "不得直接引用 KSU 包名",
    "top.yukonga.miuix.kmp.icon.extended.": "extended(rc02) 图标集已弃用，改用 icon.symbol",
    "MiuixIcons.Home": "旧 extended 图标",
    "MiuixIcons.Lock": "旧 extended 图标",
    "MiuixIcons.Layers": "旧 extended 图标",
    "MiuixIcons.Settings": "旧 extended 图标（Symbol 版是 AppSettings）",
    "ui.components.BlurredBar": "BlurredBar 已删除，改用 GlassTopAppBar",
    "ui.components.rememberBlurBackdrop": "已迁移到 ui.util.rememberBlurBackdrop",
    "ui.components.BottomBar": "已迁移到 ui.component.bottombar.BottomBar",
    "SectionCard(": "SPRoot 自造组件，复刻期应淘汰",
    "InfoRow(": "SPRoot 自造组件，复刻期应淘汰",
    "StatusBadge(": "SPRoot 自造组件，复刻期应淘汰",
    "Natives.isFullFeatured": "KSU 专有，SPRoot 无对应",
    "LocalUiMode": "KSU 的 Material/Miuix 双模式，SPRoot 只做 Miuix",
}

# 允许使用但需人工确认的告警级模式
WARN_SYMBOLS = {
    "IconButton(": "确认是 miuix basic.IconButton 而非 material3",
    "overScrollVertical(": "无 scrollBehavior 时才可用；有顶栏应用 overScrollTopAppBar",
    "isRenderEffectSupported": "KSU 用 isRuntimeShaderSupported，二者门槛不同",
}


@dataclass(frozen=True)
class Hit:
    path: str
    line: int
    text: str

    def __str__(self) -> str:
        return f"{self.path}:{self.line}: {self.text}"


def repo_root() -> Path:
    """定位仓库根（含 settings.gradle.kts 的最近祖先）。"""
    for p in [Path.cwd(), *Path.cwd().parents]:
        if (p / "settings.gradle.kts").exists():
            return p
    raise SystemExit("未找到仓库根（settings.gradle.kts）")


def read_text(path: str | Path) -> str:
    return Path(path).read_text(encoding="utf-8", errors="replace")


def write_text(path: str | Path, text: str) -> None:
    """写回 UTF-8（无 BOM），保留原有换行风格。"""
    path = Path(path)
    raw = path.read_bytes()
    newline = "\r\n" if b"\r\n" in raw else "\n"
    if newline == "\r\n":
        text = text.replace("\r\n", "\n").replace("\n", "\r\n")
    path.write_bytes(text.encode("utf-8"))


def kotlin_files(*roots: str | Path) -> list[Path]:
    """收集 Kotlin 源文件；无参数时扫 app/src/main/java。"""
    targets = [Path(r) for r in roots] or [SRC_ROOT]
    out: list[Path] = []
    for t in targets:
        t = Path(t)
        if t.is_file():
            out.append(t)
        elif t.is_dir():
            out.extend(sorted(t.rglob("*.kt")))
    return out


def rel(path: Path) -> str:
    try:
        return path.resolve().relative_to(repo_root().resolve()).as_posix()
    except ValueError:
        return path.as_posix()


def iter_lines(files: list[Path]):
    for f in files:
        for i, line in enumerate(read_text(f).splitlines(), start=1):
            yield f, i, line


def grep(files: list[Path], pattern: str, regex: bool = False) -> list[Hit]:
    hits: list[Hit] = []
    rx = re.compile(pattern) if regex else None
    for f, i, line in iter_lines(files):
        ok = rx.search(line) if rx else (pattern in line)
        if ok:
            hits.append(Hit(rel(f), i, line.strip()))
    return hits


def import_symbols(source: str) -> list[str]:
    """抽取 import 的完整符号名。"""
    return re.findall(r"^import\s+([\w.`]+)", source, flags=re.MULTILINE)


def declared_symbols(source: str) -> set[str]:
    """抽取本文件声明的顶层/内部符号名（class/object/fun/val/const/typealias/enum）。"""
    names: set[str] = set()
    for m in re.finditer(
        r"^(?:@\w+(?:\([^)]*\))?\s+)*(?:public |internal |private |inline |data |sealed |abstract |open )*"
        r"(?:fun|class|object|interface|val|var|const val|typealias|enum class)\s+"
        r"(?:<[^>]*>\s*)?(?:[\w.]+\.)?(\w+)",
        source,
        flags=re.MULTILINE,
    ):
        names.add(m.group(1))
    # 顶层 enum 常量不需要，扩展函数名去掉接收者
    return names


def miuix_symbol_icons() -> set[str]:
    """从 javap 转储中抽取全部图标名（getXxx 形式）。"""
    if not MIIX_API.exists():
        return set()
    text = read_text(MIIX_API)
    return set(re.findall(r"\bget([A-Z]\w*)\(", text))


def report(title: str, items: list[str]) -> int:
    """统一输出并返回退出码（有问题即 1）。"""
    print(f"== {title} ==")
    if not items:
        print("  OK")
        return 0
    for it in items:
        print(f"  {it}")
    print(f"  共 {len(items)} 项")
    return 1


def main_guard(fn) -> None:
    sys.exit(fn())
