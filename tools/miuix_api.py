#!/usr/bin/env python3
"""查 miuix AAR 里某个类/内部类的成员（javap 直查，权威）。

用途：`tools/miuix_params.py --fn` 只能查 composable 的形参名（metadata），
但枚举成员、默认值常量、内部类成员这些都在字节码里，需要 javap。

用法:
    python tools/miuix_api.py SliderDefaults
    python tools/miuix_api.py 'SliderDefaults$SliderHapticEffect'
    python tools/miuix_api.py GlassDialogDefaults --grep get
    python tools/miuix_api.py --classes Slider       # 列出类名里含 Slider 的所有类
"""

from __future__ import annotations

import argparse
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ktlib as K  # noqa: E402

JAVAP = Path(r"D:\dsh\.111\toolchain\jdk\jdk-21.0.13.1+2\bin\javap.exe")
GRADLE_HOME = Path(r"D:\dsh\.111\gradle-home")


def jars() -> list[Path]:
    return sorted(GRADLE_HOME.glob("caches/9.9.3/transforms/*/transformed/miuix-*/jars/classes.jar"))


def all_classes() -> list[tuple[str, Path]]:
    """返回 (全限定类名, jar) 列表。"""
    out: list[tuple[str, Path]] = []
    jar_exe = JAVAP.parent / "jar.exe"
    for jar in jars():
        names = subprocess.run(
            [str(jar_exe), "tf", str(jar)],
            capture_output=True, text=True, check=True,
        ).stdout.splitlines()
        for n in names:
            if n.endswith(".class"):
                out.append((n[:-6].replace("/", "."), jar))
    return out


def resolve(simple: str) -> list[tuple[str, Path]]:
    """把用户输入的类名解析成 (fqcn, jar)；支持简单名、`Outer$Inner`、全限定名。"""
    classes = all_classes()
    hits: list[tuple[str, Path]] = []
    for fqcn, jar in classes:
        tail = fqcn.rsplit(".", 1)[-1]
        if tail == simple or fqcn == simple or fqcn.endswith("." + simple):
            hits.append((fqcn, jar))
    return hits


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("name", nargs="?", help="类名（简单名 / Outer$Inner / 全限定名）")
    ap.add_argument("--grep", default=None, help="只显示含该子串的行")
    ap.add_argument("--classes", action="store_true", help="列出匹配的类名，不做 javap")
    ap.add_argument("--max", type=int, default=40)
    args = ap.parse_args()

    if not args.name:
        ap.error("需要类名")

    hits = resolve(args.name)
    if not hits:
        print(f"未找到类 {args.name}")
        return 1

    if args.classes:
        for fqcn, _ in hits[: args.max]:
            print(fqcn)
        if len(hits) > args.max:
            print(f"... 共 {len(hits)} 个")
        return 0

    fqcn, jar = hits[0]
    print(f"# {fqcn}  ({jar.name})")
    out = subprocess.run(
        [str(JAVAP), "-p", "-cp", str(jar), fqcn],
        capture_output=True, text=True, errors="replace",
    )
    text = out.stdout or out.stderr
    if args.grep:
        lines = [ln for ln in text.splitlines() if args.grep in ln]
        print("\n".join(lines) if lines else f"（无匹配 `{args.grep}`）")
    else:
        print(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
