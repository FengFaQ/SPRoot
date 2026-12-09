#!/usr/bin/env python3
"""一站式静态自检入口（本机禁编译，用这个替代 `gradle check`）。

依次跑：
  1. kt_audit            禁用符号 / 工程内 import / miuix 图标名
  2. miuix_params        miuix composable 的具名参数是否合法
  3. miuix_arg_types     miuix composable 的具名参数**类型**是否正确
  4. kt_missing_imports  可疑未解析引用
  5. kt_local_fn_order   局部函数调用早于声明（Kotlin 硬错误，前四个都抓不到）

用法:
    python tools/check.py             # 全部
    python tools/check.py --fast      # 跳过耗时最久的参数名校验
"""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
STEPS = [
    ("kt_audit.py", []),
    ("miuix_params.py", []),
    ("miuix_arg_types.py", []),
    ("kt_missing_imports.py", []),
    ("kt_local_fn_order.py", []),
]


def run(script: str, extra: list[str]) -> int:
    print(f"\n{'=' * 60}\n>>> {script}\n{'=' * 60}", flush=True)
    cmd = [sys.executable, "-X", "utf8", str(HERE / script), *extra]
    return subprocess.run(cmd, cwd=HERE.parent).returncode


def main() -> int:
    args = sys.argv[1:]
    steps = STEPS
    if "--fast" in args:
        steps = [s for s in STEPS if s[0] not in {"miuix_params.py", "miuix_arg_types.py"}]

    failed: list[str] = []
    for script, extra in steps:
        if run(script, extra) != 0:
            failed.append(script)

    print(f"\n{'=' * 60}")
    if failed:
        print(f"失败: {', '.join(failed)}")
        return 1
    print("全部通过——可以提交，交给 GitHub Actions 编译")
    return 0


if __name__ == "__main__":
    sys.exit(main())
