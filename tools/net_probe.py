#!/usr/bin/env python3
"""网络连通性探针：确认推送/拉取前链路是否可用。

本机不走系统代理，直连 github.com 与 gh-proxy.org。TLS 握手曾出现
``SSL: UNEXPECTED_EOF_WHILE_READING``（多站点同时失败 → 链路被中断而非单站故障）。
本工具按「DNS → TCP → TLS → HTTP」四层逐个探测，输出每一层的成败与耗时，
用来区分「代理挂了」「DNS 污染」「TLS 被重置」「单纯超时」。

用法:
    python tools/net_probe.py                  # 默认探 github + gh-proxy
    python tools/net_probe.py --hosts a.com b.com
    python tools/net_probe.py --proxy http://127.0.0.1:7897   # 经代理探测
    python tools/net_probe.py --port-scan      # 顺带扫常见本地代理端口
退出码：0 = 目标主机 HTTPS 全部可达；1 = 有失败。
"""

from __future__ import annotations

import argparse
import socket
import ssl
import sys
import time
import urllib.request

DEFAULT_HOSTS = ["api.github.com", "github.com", "gh-proxy.org"]
COMMON_PROXY_PORTS = [7890, 7891, 7897, 8080, 1080, 10808, 2080, 20171]


def probe_dns(host: str) -> tuple[bool, str]:
    t = time.time()
    try:
        ip = socket.gethostbyname(host)
        return True, f"{ip} ({time.time() - t:.2f}s)"
    except Exception as e:  # noqa: BLE001
        return False, f"{type(e).__name__}: {e}"


def probe_tcp(host: str, port: int = 443) -> tuple[bool, str]:
    t = time.time()
    s = socket.socket()
    s.settimeout(10)
    try:
        s.connect((host, port))
        return True, f"{time.time() - t:.2f}s"
    except Exception as e:  # noqa: BLE001
        return False, f"{type(e).__name__}: {e}"
    finally:
        s.close()


def probe_tls(host: str) -> tuple[bool, str]:
    t = time.time()
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    try:
        with socket.create_connection((host, 443), timeout=10) as raw:
            with ctx.wrap_socket(raw, server_hostname=host) as tls:
                return True, f"{tls.version()} ({time.time() - t:.2f}s)"
    except Exception as e:  # noqa: BLE001
        return False, f"{type(e).__name__}: {e}"


def probe_http(url: str, proxy: str | None) -> tuple[bool, str]:
    t = time.time()
    handlers = []
    if proxy:
        handlers.append(urllib.request.ProxyHandler({"http": proxy, "https": proxy}))
    opener = urllib.request.build_opener(*handlers)
    try:
        with opener.open(url, timeout=25) as r:
            return True, f"HTTP {r.status} ({time.time() - t:.2f}s)"
    except Exception as e:  # noqa: BLE001
        return False, f"{type(e).__name__}: {str(e)[:90]}"


def scan_ports() -> None:
    print("\n-- 本地代理端口扫描 --")
    for port in COMMON_PROXY_PORTS:
        s = socket.socket()
        s.settimeout(1.5)
        try:
            s.connect(("127.0.0.1", port))
            print(f"  :{port} OPEN")
        except Exception:  # noqa: BLE001
            print(f"  :{port} closed")
        finally:
            s.close()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--hosts", nargs="*", default=DEFAULT_HOSTS)
    ap.add_argument("--proxy", default=None, help="如 http://127.0.0.1:7897")
    ap.add_argument("--port-scan", action="store_true")
    args = ap.parse_args()

    all_ok = True
    for host in args.hosts:
        print(f"\n== {host} ==")
        for label, fn in (("DNS", probe_dns), ("TCP", probe_tcp), ("TLS", probe_tls)):
            ok, detail = fn(host)
            print(f"  {label:3} {'OK  ' if ok else 'FAIL'} {detail}")
            if not ok:
                all_ok = False
                break
        else:
            ok, detail = probe_http(f"https://{host}/", args.proxy)
            print(f"  HTTP{' ' * 1} {'OK  ' if ok else 'FAIL'} {detail}")
            all_ok = all_ok and ok

    if args.port_scan:
        scan_ports()

    print("\n结论：" + ("链路可用" if all_ok else "链路异常（看上面哪一层先失败）"))
    return 0 if all_ok else 1


if __name__ == "__main__":
    sys.exit(main())
