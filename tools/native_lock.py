#!/usr/bin/env python3
"""维护 app/native.lock.json：核对 artifact 是否还在、sha256 是否漂移、必要时重钉 run_id。

## 为什么需要它（真实故障）

`app/native.lock.json` 用 `<run_id> + artifact 名` 精确定位三个原生二进制，CI 只按它下载并
校验 sha256。2026-12-09 的 APK 构建失败在第一步：

    ##[error]run 42488321400 中找不到 artifact magiskboot-arm64

`magiskboot` 的 `run_id` 被钉在了 `42488321400`——那是 **engine-arm64** 工作流的一次运行
（2026-11-08），它根本不产出 magiskboot。`magiskboot-arm64` 实际在 run `43539470760`
（与 engine 同一次运行，2026-11-14）。→ 只要任一 component 的 run_id 指错，或 artifact
过期被清理，整个 APK 构建就挂在这一步，且报错信息完全不提 sha 或版本。

## 子命令

    verify              逐个核对：artifact 是否存在、sha256/size 是否与 lock 一致
    repin               同 verify，但 sha 一致却 run 指错时，自动改写 run_id
    list                列出仓库里所有同名 artifact（含 run/时间/是否过期）

## 用法

    python tools/native_lock.py list
    python tools/native_lock.py verify
    python tools/native_lock.py verify --component magiskboot
    python tools/native_lock.py repin --dry-run
    python tools/native_lock.py repin

退出码：0 全部一致；1 有漂移或缺失。
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import sys
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import gh  # noqa: E402

LOCK = Path(__file__).resolve().parent.parent / "app" / "native.lock.json"


# --------------------------------------------------------------------------- 下载
class _StripAuthOnRedirect(urllib.request.HTTPRedirectHandler):
    """artifact zip 会 302 到 Azure Blob；把 Authorization 带过去会被拒。"""

    def redirect_request(self, req, fp, code, msg, headers, newurl):  # noqa: D102
        new = super().redirect_request(req, fp, code, msg, headers, newurl)
        if new is not None:
            for k in list(new.headers):
                if k.lower() == "authorization":
                    del new.headers[k]
            new.unredirected_hdrs.pop("Authorization", None)
        return new


_OPENER = urllib.request.build_opener(_StripAuthOnRedirect)


def download_artifact(artifact_id: int, token: str) -> bytes:
    url = f"{gh.API}/repos/{gh.REPO_SLUG}/actions/artifacts/{artifact_id}/zip"
    req = urllib.request.Request(url)
    req.add_header("Authorization", f"Bearer {token}")
    req.add_header("Accept", "application/vnd.github+json")
    with _OPENER.open(req, timeout=180) as r:
        return r.read()


def artifacts_in_run(run_id: int, token: str) -> list[dict]:
    d = gh.api(f"/repos/{gh.REPO_SLUG}/actions/runs/{run_id}/artifacts?per_page=100", token)
    return d["artifacts"]


def all_artifacts(token: str) -> list[dict]:
    out, page = [], 1
    while True:
        d = gh.api(f"/repos/{gh.REPO_SLUG}/actions/artifacts?per_page=100&page={page}", token)
        out.extend(d["artifacts"])
        if len(d["artifacts"]) < 100:
            return out
        page += 1


def pick_file(blob: bytes, wanted: str) -> bytes:
    """artifact zip 里可能带子目录，按 basename 匹配。"""
    zf = zipfile.ZipFile(io.BytesIO(blob))
    names = zf.namelist()
    for n in names:
        if n.rsplit("/", 1)[-1] == wanted:
            return zf.read(n)
    for n in names:
        if n.rsplit("/", 1)[-1].startswith(wanted):
            return zf.read(n)
    raise KeyError(f"zip 内没有 {wanted}，实际内容：{names}")


# --------------------------------------------------------------------------- 子命令
def cmd_list(args) -> int:
    token = gh.get_token()
    print(f"{'artifact':<34} {'run':<13} {'大小':>10}  过期  创建时间")
    for a in all_artifacts(token):
        mark = "YES" if a["expired"] else "-"
        print(f"{a['name']:<34} {a['workflow_run']['id']:<13} "
              f"{a['size_in_bytes']:>10}  {mark:<5} {a['created_at']}")
    return 0


def _check_one(comp: str, spec: dict, token: str, repin: bool, dry: bool) -> tuple[bool, bool]:
    """返回 (一致, 已改写)。"""
    name, target = spec["artifact"], spec["target"]
    want_sha, want_size = spec["sha256"], spec["size"]
    pinned_run = spec["run_id"]

    found = next((a for a in artifacts_in_run(pinned_run, token) if a["name"] == name), None)
    data = None
    if found is None:
        print(f"  {comp}: run {pinned_run} 里没有 artifact「{name}」")
        cands = [a for a in all_artifacts(token) if a["name"] == name and not a["expired"]]
        if not cands:
            print(f"  {comp}: FAIL 仓库里也没有未过期的「{name}」——需重新跑对应工作流产出")
            return False, False
        cands.sort(key=lambda a: a["created_at"], reverse=True)
        found = cands[0]
        print(f"  {comp}: 改用最新可用 artifact {found['id']}"
              f"（run {found['workflow_run']['id']}，{found['created_at']}）")
    else:
        print(f"  {comp}: run {pinned_run} 里找到 artifact {found['id']}")

    blob = download_artifact(found["id"], token)
    data = pick_file(blob, spec["file"])
    got_sha = hashlib.sha256(data).hexdigest()
    got_size = len(data)
    if got_sha != want_sha or got_size != want_size:
        print(f"  {comp}: FAIL 内容与 lock 不符 → 实际 sha256={got_sha} size={got_size}，"
              f"锁定 sha256={want_sha} size={want_size}")
        print(f"  {comp}: 说明上游重建过该二进制；确认无误后手动更新 lock 的 sha256/size/run_id")
        return False, False
    print(f"  {comp}: OK sha256={got_sha[:16]}… size={got_size}（与 lock 一致）")

    new_run = found["workflow_run"]["id"]
    if new_run == pinned_run:
        return True, False
    if not repin:
        print(f"  {comp}: 建议 repin run_id {pinned_run} → {new_run}")
        return False, False
    if dry:
        print(f"  {comp}: [dry-run] 将改写 run_id {pinned_run} → {new_run}")
        return True, False
    spec["run_id"] = new_run
    print(f"  {comp}: 已改写 run_id {pinned_run} → {new_run}")
    return True, True


def cmd_verify(args, repin: bool = False) -> int:
    token = gh.get_token()
    if not token:
        print("FAIL 取不到 github.com 凭据（artifact 接口必须带 token）")
        return 1
    lock = json.loads(LOCK.read_text(encoding="utf-8"))
    comps = [(k, v) for k, v in lock.items()
             if isinstance(v, dict) and "artifact" in v
             and (args.component is None or k == args.component)]
    if not comps:
        print(f"lock 里没有匹配的 component（{args.component}）")
        return 1

    print(f"核对 {LOCK.name}：{len(comps)} 个组件")
    ok, changed = True, []
    for comp, spec in comps:
        good, wrote = _check_one(comp, spec, token, repin, args.dry_run)
        ok = ok and good
        if wrote:
            changed.append(comp)

    if changed:
        if args.dry_run:
            print(f"\n[dry-run] 将更新 {len(changed)} 个 run_id：{', '.join(changed)}")
        else:
            import datetime
            lock["_updated"] = datetime.date.today().isoformat()
            LOCK.write_text(json.dumps(lock, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            print(f"\n已写回 {LOCK}：更新 {len(changed)} 个 run_id（{', '.join(changed)}）")

    print("\n" + ("全部一致" if ok else "存在不一致，见上方 FAIL"))
    return 0 if ok else 1


def main() -> int:
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)

    p = sub.add_parser("list")
    p.set_defaults(func=cmd_list)

    p = sub.add_parser("verify")
    p.add_argument("--component", default=None)
    p.add_argument("--dry-run", action="store_true")
    p.set_defaults(func=lambda a: cmd_verify(a, repin=False))

    p = sub.add_parser("repin")
    p.add_argument("--component", default=None)
    p.add_argument("--dry-run", action="store_true")
    p.set_defaults(func=lambda a: cmd_verify(a, repin=True))

    args = ap.parse_args()
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
