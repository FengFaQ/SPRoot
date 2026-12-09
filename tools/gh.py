#!/usr/bin/env python3
"""GitHub 侧操作一站式脚本：推拉代码 + 查 Actions 构建结果。

为什么不用 `git push origin`：
  仓库 origin 指向 `https://gh-proxy.org/https://github.com/FengFaQ/SPRoot.git`，
  git 会向 gh-proxy.org 要凭据 → 无人值守环境下卡死在 GUI 提示（真实故障 2026-12-09）。
  本脚本改用凭据管理器里已有的 github.com token，经 `http.extraheader` 注入，
  推送/拉取都走 github.com 直连，无需交互，也不把 token 写进 .git/config。

子命令:
    push                推当前分支到 github.com
    fetch               更新 origin/* 跟踪引用（不动工作树）
    runs [--limit N]    列出最近的工作流运行
    watch [--wait]      盯最近一次运行的结论；--wait 时轮询直到结束

用法:
    python tools/gh.py push
    python tools/gh.py runs --limit 5
    python tools/gh.py watch --wait
退出码：0 成功 / 构建通过；1 失败。
"""

from __future__ import annotations

import argparse
import base64
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

REPO_SLUG = "FengFaQ/SPRoot"
PUSH_URL = f"https://github.com/{REPO_SLUG}.git"
ROOT = Path(__file__).resolve().parent.parent
API = "https://api.github.com"


# --------------------------------------------------------------------------- 基础设施
def sh(args: list[str], timeout: int = 900) -> subprocess.CompletedProcess:
    return subprocess.run(args, cwd=ROOT, capture_output=True, text=True, timeout=timeout)


def get_token() -> str | None:
    p = subprocess.run(
        ["git", "-c", "credential.interactive=false", "credential", "fill"],
        input="protocol=https\nhost=github.com\n\n",
        capture_output=True,
        text=True,
        cwd=ROOT,
        env={**os.environ, "GIT_TERMINAL_PROMPT": "0", "GCM_INTERACTIVE": "never"},
        timeout=60,
    )
    for line in p.stdout.splitlines():
        if line.startswith("password="):
            return line[len("password="):].strip()
    return None


def api(path: str, token: str | None = None) -> dict | list:
    req = urllib.request.Request(f"{API}{path}")
    req.add_header("Accept", "application/vnd.github+json")
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r)


def auth_git(token: str) -> list[str]:
    basic = base64.b64encode(f"x-access-token:{token}".encode()).decode()
    return ["-c", "credential.helper=", "-c", f"http.extraheader=AUTHORIZATION: basic {basic}"]


# --------------------------------------------------------------------------- 子命令
def cmd_push(args) -> int:
    token = get_token()
    if not token:
        print("FAIL 取不到 github.com 凭据")
        return 1
    cmd = ["git", *auth_git(token), "push", PUSH_URL, args.branch]
    if args.dry_run:
        print("将执行：git <auth> push " + PUSH_URL + " " + args.branch)
        return 0
    p = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, timeout=900)
    print((p.stdout + p.stderr).strip())
    if p.returncode != 0:
        print(f"FAIL push 退出码 {p.returncode}")
        return 1
    # 推送成功后把 origin/<branch> 跟着更新，避免 "领先 N 个提交" 误报
    head = sh(["git", "rev-parse", "HEAD"]).stdout.strip()
    if head:
        sh(["git", "update-ref", f"refs/remotes/origin/{args.branch}", head])
    print(f"OK 已推送 {head[:7]} 到 {REPO_SLUG}:{args.branch}")
    return 0


def cmd_fetch(args) -> int:
    token = get_token()
    if not token:
        print("FAIL 取不到 github.com 凭据")
        return 1
    p = subprocess.run(
        ["git", *auth_git(token), "fetch", PUSH_URL, f"+refs/heads/*:refs/remotes/origin/*"],
        cwd=ROOT, capture_output=True, text=True, timeout=900,
    )
    print((p.stdout + p.stderr).strip() or "OK 无变化")
    return 0 if p.returncode == 0 else 1


def _fmt_run(r: dict) -> str:
    return (
        f"{r['id']:<12} {r['name'][:26]:<26} {r['status']:<12} "
        f"{str(r.get('conclusion')):<10} {r['head_sha'][:7]}  {r['created_at']}"
    )


def cmd_runs(args) -> int:
    token = get_token()
    runs = api(f"/repos/{REPO_SLUG}/actions/runs?per_page={args.limit}", token)
    print(f"{'ID':<12} {'工作流':<26} {'状态':<12} {'结论':<10} {'SHA':<7}  创建时间")
    for r in runs["workflow_runs"]:
        print(_fmt_run(r))
    return 0


def _download_log_zip(run_id: int, token: str) -> bytes:
    """下载 run 的全部日志（zip 包）。匿名 403，必须带 token。"""
    req = urllib.request.Request(f"{API}/repos/{REPO_SLUG}/actions/runs/{run_id}/logs")
    req.add_header("Authorization", f"Bearer {token}")
    req.add_header("Accept", "application/vnd.github+json")
    with urllib.request.urlopen(req, timeout=120) as r:
        return r.read()


def cmd_logs(args) -> int:
    """拉取失败步骤的日志并抽取错误行。

    GitHub 的日志 zip 里每个步骤一个 .txt，命名 `<job序号>_<job名>/<步骤序号>_<步骤名>.txt`。
    只打印失败 job 的失败步骤，且只留错误上下文，避免把几万行日志灌进终端。
    """
    import io
    import re
    import zipfile

    token = get_token()
    if not token:
        print("FAIL 取不到 github.com 凭据（日志接口必须带 token）")
        return 1

    run_id = args.run_id
    if run_id is None:
        runs = api(f"/repos/{REPO_SLUG}/actions/runs?per_page=10", token)
        failed = [r for r in runs["workflow_runs"]
                  if r.get("conclusion") not in (None, "success", "skipped", "neutral")]
        if not failed:
            print("最近 10 个运行没有失败")
            return 0
        run_id = failed[0]["id"]
        print(f"自动选中最近失败的运行 {run_id}（{failed[0]['name']}）")

    jobs = api(f"/repos/{REPO_SLUG}/actions/runs/{run_id}/jobs", token)["jobs"]
    bad_jobs = [j for j in jobs if j.get("conclusion") not in ("success", "skipped", "neutral")]
    print(f"运行 {run_id}：{len(jobs)} 个 job，{len(bad_jobs)} 个未通过")
    for j in bad_jobs:
        print(f"  FAIL job {j['name']} → {j.get('conclusion')}")
        for s in j.get("steps", []):
            if s.get("conclusion") not in ("success", "skipped", "neutral"):
                print(f"     └ 步骤“{s['name']}” → {s.get('conclusion')}")

    if not bad_jobs and not args.all:
        return 0

    try:
        blob = _download_log_zip(run_id, token)
    except urllib.error.HTTPError as e:
        print(f"FAIL 下载日志失败 HTTP {e.code}（可能需要 repo scope）")
        return 1

    zf = zipfile.ZipFile(io.BytesIO(blob))
    # 每条错误行 + 它前面两行，拼成上下文块
    err_pat = re.compile(
        r"(^e: |error:|FAILED|FAILURE|Caused by:|Exception|Unresolved reference|"
        r"> Task .* FAILED|\*\*\* What went wrong)", re.I)
    wanted = []
    bad_names = [j["name"] for j in bad_jobs] or []
    for name in zf.namelist():
        if not name.endswith(".txt"):
            continue
        if bad_names and not any(b in name for b in bad_names):
            continue
        if args.step and args.step.lower() not in name.lower():
            continue
        text = zf.read(name).decode("utf-8", errors="replace").splitlines()
        hits = [i for i, ln in enumerate(text) if err_pat.search(ln)]
        if not hits:
            continue
        wanted.append(f"\n===== {name}（{len(text)} 行，{len(hits)} 处错误）=====")
        shown = set()
        for i in hits[: args.max_hits]:
            lo, hi = max(0, i - 2), min(len(text), i + 3)
            if any(k in shown for k in range(lo, hi)):
                continue
            shown.update(range(lo, hi))
            wanted.extend(text[lo:hi])
            wanted.append("  ---")

    if not wanted:
        print("\n（失败步骤日志里没有匹配到错误行；加 --all 或 --step 关键词再看）")
        return 0
    print("\n".join(wanted))
    return 0


def cmd_watch(args) -> int:
    token = get_token()
    deadline = time.time() + args.timeout
    last = None
    while True:
        runs = api(f"/repos/{REPO_SLUG}/actions/runs?per_page={args.limit}", token)
        rows = runs["workflow_runs"]
        if not rows:
            print("没有运行记录")
            return 1
        summary = tuple((r["id"], r["status"], r.get("conclusion")) for r in rows)
        if summary != last:
            print(f"\n[{time.strftime('%H:%M:%S')}]")
            for r in rows:
                print("  " + _fmt_run(r))
            last = summary
        pending = [r for r in rows if r["status"] != "completed"]
        if not pending:
            failed = [r for r in rows if r.get("conclusion") not in ("success", "skipped", "neutral")]
            for r in failed:
                print(f"FAIL {r['name']} → {r.get('conclusion')}  {r['html_url']}")
            return 0 if not failed else 1
        if not args.wait or time.time() > deadline:
            print(f"\n仍有 {len(pending)} 个运行未完成"
                  + ("" if args.wait else "（加 --wait 可等待）"))
            return 0
        time.sleep(args.interval)


def main() -> int:
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)

    p = sub.add_parser("push")
    p.add_argument("--branch", default="main")
    p.add_argument("--dry-run", action="store_true")
    p.set_defaults(func=cmd_push)

    p = sub.add_parser("fetch")
    p.set_defaults(func=cmd_fetch)

    p = sub.add_parser("runs")
    p.add_argument("--limit", type=int, default=5)
    p.set_defaults(func=cmd_runs)

    p = sub.add_parser("watch")
    p.add_argument("--limit", type=int, default=4)
    p.add_argument("--wait", action="store_true")
    p.add_argument("--interval", type=int, default=20)
    p.add_argument("--timeout", type=int, default=1800)
    p.set_defaults(func=cmd_watch)

    p = sub.add_parser("logs")
    p.add_argument("run_id", nargs="?", type=int, default=None,
                   help="运行 id；省略则自动选最近失败的那次")
    p.add_argument("--step", default=None, help="只看得名含该关键词的步骤")
    p.add_argument("--all", action="store_true", help="即使没有失败 job 也打印日志")
    p.add_argument("--max-hits", type=int, default=20)
    p.set_defaults(func=cmd_logs)

    args = ap.parse_args()
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
