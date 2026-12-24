#!/usr/bin/env python3
"""
FlipPulse Mac Telemetry, AI Quota & Session Daemon.

Zero external dependencies (Python 3 stdlib only).
Serves:
  - Mac device utilization (RAM, CPU, Disk, Memory Pressure, Swap) for concentric rings
  - Focused AI remaining quota for Antigravity, Codex, and Claude
  - Live session processes (Antigravity conversations, Codex sessions, Claude sessions,
    Rex terminal sessions, plus custom pushed tasks)
  - Push APIs: POST /api/tasks and POST /api/quotas
"""

from __future__ import annotations

import argparse
import ctypes
import glob
import json
import os
import re
import shutil
import socket
import sqlite3
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import urlparse


CONFIG_DIR = Path.home() / ".config" / "flippulse"
TASKS_FILE = CONFIG_DIR / "tasks.json"
QUOTAS_FILE = CONFIG_DIR / "quotas.json"
DEFAULT_PORT = 9847
POLL_INTERVAL_SEC = 3.0

STATUS_PRIORITY = {"waiting": 0, "error": 1, "running": 2, "idle": 3, "done": 4}


def run_cmd(cmd: list[str], timeout: float = 2.0) -> str:
    try:
        res = subprocess.run(
            cmd,
            capture_output=True,
            text=True,
            timeout=timeout,
            check=False,
        )
        return res.stdout.strip()
    except Exception:
        return ""


def detect_tailscale_ip() -> str:
    ts_bin = shutil.which("tailscale") or "/opt/homebrew/bin/tailscale"
    if not os.path.exists(ts_bin):
        return ""
    out = run_cmd([ts_bin, "ip", "-4"], timeout=2.0)
    for line in out.splitlines():
        line = line.strip()
        if re.match(r"^\d+\.\d+\.\d+\.\d+$", line):
            return line
    return ""


def detect_lan_ip() -> str:
    """Best-effort local RFC1918 LAN IPv4 for automatic fallback when Tailscale VPN is paused."""
    for iface in ("en0", "en1"):
        ip = run_cmd(["/usr/sbin/ipconfig", "getifaddr", iface], timeout=1.0)
        if re.match(r"^(?:192\.168\.|10\.|172\.(?:1[6-9]|2\d|3[01])\.)", ip):
            return ip
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.settimeout(0.5)
        s.connect(("192.168.1.1", 80))
        ip = s.getsockname()[0]
        s.close()
        if re.match(r"^(?:192\.168\.|10\.|172\.(?:1[6-9]|2\d|3[01])\.)", ip):
            return ip
    except Exception:
        pass
    return ""


def format_duration_short(seconds: int) -> str:
    if seconds <= 0:
        return "soon"
    days, rem = divmod(seconds, 86400)
    hours, rem = divmod(rem, 3600)
    mins = rem // 60
    if days > 0:
        return f"{days}d{hours}h"
    if hours > 0:
        return f"{hours}h{mins}m"
    return f"{max(1, mins)}m"


def collect_memory() -> dict[str, Any]:
    gb = 1024.0 ** 3
    if sys.platform.startswith("linux"):
        info: dict[str, int] = {}
        try:
            for line in Path("/proc/meminfo").read_text(encoding="utf-8", errors="ignore").splitlines():
                m = re.match(r"^([^:]+):\s+(\d+)", line)
                if m:
                    info[m.group(1)] = int(m.group(2)) * 1024
        except Exception:
            pass
        total_bytes = info.get("MemTotal", 0)
        avail_bytes = info.get("MemAvailable", info.get("MemFree", 0))
        used_bytes = max(0, total_bytes - avail_bytes)
        used_pct = round((used_bytes / total_bytes) * 100.0, 1) if total_bytes else 0.0
        swap_total = info.get("SwapTotal", 0)
        swap_free = info.get("SwapFree", 0)
        swap_used_mb = round(max(0, swap_total - swap_free) / (1024.0 ** 2))
        pressure = "critical" if used_pct >= 92 else ("warn" if used_pct >= 84 else "normal")
        return {
            "total_gb": round(total_bytes / gb, 1),
            "used_gb": round(used_bytes / gb, 1),
            "free_gb": round(avail_bytes / gb, 1),
            "used_percent": used_pct,
            "pressure": pressure,
            "wired_gb": 0.0,
            "compressed_gb": 0.0,
            "swap_used_mb": swap_used_mb,
            "swap_total_mb": round(swap_total / (1024.0 ** 2)),
        }

    if sys.platform == "win32":
        class MEMORYSTATUSEX(ctypes.Structure):
            _fields_ = [
                ("dwLength", ctypes.c_ulong),
                ("dwMemoryLoad", ctypes.c_ulong),
                ("ullTotalPhys", ctypes.c_ulonglong),
                ("ullAvailPhys", ctypes.c_ulonglong),
                ("ullTotalPageFile", ctypes.c_ulonglong),
                ("ullAvailPageFile", ctypes.c_ulonglong),
                ("ullTotalVirtual", ctypes.c_ulonglong),
                ("ullAvailVirtual", ctypes.c_ulonglong),
                ("ullAvailExtendedVirtual", ctypes.c_ulonglong),
            ]
        try:
            stat = MEMORYSTATUSEX()
            stat.dwLength = ctypes.sizeof(MEMORYSTATUSEX)
            ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(stat))  # type: ignore[attr-defined]
            total_b = stat.ullTotalPhys
            avail_b = stat.ullAvailPhys
            used_b = max(0, total_b - avail_b)
            used_pct = round((used_b / total_b) * 100.0, 1) if total_b else float(stat.dwMemoryLoad)
            pressure = "critical" if used_pct >= 92 else ("warn" if used_pct >= 84 else "normal")
            return {
                "total_gb": round(total_b / gb, 1),
                "used_gb": round(used_b / gb, 1),
                "free_gb": round(avail_b / gb, 1),
                "used_percent": used_pct,
                "pressure": pressure,
                "wired_gb": 0.0,
                "compressed_gb": 0.0,
                "swap_used_mb": 0,
                "swap_total_mb": 0,
            }
        except Exception:
            pass

    total_bytes = int(run_cmd(["/usr/sbin/sysctl", "-n", "hw.memsize"]) or "0")
    vm_out = run_cmd(["vm_stat"])
    page_size = 16384
    m_page = re.search(r"page size of (\d+) bytes", vm_out)
    if m_page:
        page_size = int(m_page.group(1))

    stats: dict[str, int] = {}
    for line in vm_out.splitlines():
        m = re.match(r'^"?([^":]+)"?:\s+(\d+)\.', line.strip())
        if m:
            stats[m.group(1)] = int(m.group(2))

    anonymous = stats.get("Anonymous pages", 0)
    active = stats.get("Pages active", 0)
    wired = stats.get("Pages wired down", 0)
    compressed = stats.get("Pages occupied by compressor", 0)
    purgeable = stats.get("Pages purgeable", 0)

    if anonymous > 0:
        app_pages = max(0, anonymous - purgeable)
        used_pages = app_pages + wired + compressed
    else:
        used_pages = active + wired + compressed

    used_bytes = min(total_bytes, used_pages * page_size) if total_bytes else used_pages * page_size
    free_bytes = max(0, total_bytes - used_bytes)
    used_pct = round((used_bytes / total_bytes) * 100.0, 1) if total_bytes else 0.0

    level_raw = run_cmd(["/usr/sbin/sysctl", "-n", "kern.memorystatus_vm_pressure_level"])
    pressure_map = {"1": "normal", "2": "warn", "4": "critical"}
    pressure = pressure_map.get(level_raw, "normal")

    swap_out = run_cmd(["/usr/sbin/sysctl", "-n", "vm.swapusage"])
    swap_used_mb = 0.0
    swap_total_mb = 0.0
    m_su = re.search(r"used\s*=\s*([\d.]+)([MG])", swap_out)
    m_st = re.search(r"total\s*=\s*([\d.]+)([MG])", swap_out)
    if m_su:
        swap_used_mb = float(m_su.group(1)) * (1024.0 if m_su.group(2) == "G" else 1.0)
    if m_st:
        swap_total_mb = float(m_st.group(1)) * (1024.0 if m_st.group(2) == "G" else 1.0)

    gb = 1024.0 ** 3
    return {
        "total_gb": round(total_bytes / gb, 1),
        "used_gb": round(used_bytes / gb, 1),
        "free_gb": round(free_bytes / gb, 1),
        "used_percent": used_pct,
        "pressure": pressure,
        "wired_gb": round((wired * page_size) / gb, 1),
        "compressed_gb": round((compressed * page_size) / gb, 1),
        "swap_used_mb": round(swap_used_mb),
        "swap_total_mb": round(swap_total_mb),
    }


def collect_disk() -> dict[str, Any]:
    try:
        root_path = os.path.abspath(os.sep)
        usage = shutil.disk_usage(root_path)
        gb = 1024.0 ** 3
        total_gb = round(usage.total / gb, 1)
        used_gb = round(usage.used / gb, 1)
        free_gb = round(usage.free / gb, 1)
        used_pct = round((usage.used / usage.total) * 100.0, 1) if usage.total else 0.0
        return {
            "total_gb": total_gb,
            "used_gb": used_gb,
            "free_gb": free_gb,
            "used_percent": used_pct,
        }
    except Exception:
        return {"total_gb": 0.0, "used_gb": 0.0, "free_gb": 0.0, "used_percent": 0.0}


def collect_uptime_sec() -> int:
    if sys.platform.startswith("linux"):
        try:
            raw = Path("/proc/uptime").read_text(encoding="utf-8").split()[0]
            return max(0, int(float(raw)))
        except Exception:
            return 0
    if sys.platform == "win32":
        try:
            return max(0, int(ctypes.windll.kernel32.GetTickCount64() // 1000))  # type: ignore[attr-defined]
        except Exception:
            return 0
    out = run_cmd(["/usr/sbin/sysctl", "-n", "kern.boottime"])
    m = re.search(r"sec\s*=\s*(\d+)", out)
    if m:
        return max(0, int(time.time()) - int(m.group(1)))
    return 0


class _KernelCpuSampler:
    """Zero-subprocess kernel CPU% sampler (Mach host_statistics on macOS, /proc/stat on Linux)."""

    def __init__(self) -> None:
        self._prev: tuple[int, int] | None = None
        self._last_pct: float | None = None
        self._libc = None
        if sys.platform == "darwin":
            try:
                libc = ctypes.CDLL("/usr/lib/libSystem.B.dylib")
                libc.mach_host_self.restype = ctypes.c_uint
                self._libc = libc
            except Exception:
                self._libc = None

    def _read_busy_total(self) -> tuple[int, int] | None:
        if sys.platform == "darwin" and self._libc is not None:
            try:
                arr = (ctypes.c_uint * 4)()
                cnt = ctypes.c_uint(4)  # HOST_CPU_LOAD_INFO_COUNT
                kr = self._libc.host_statistics(self._libc.mach_host_self(), 3, ctypes.byref(arr), ctypes.byref(cnt))
                if kr == 0:
                    user, system, idle, nice = int(arr[0]), int(arr[1]), int(arr[2]), int(arr[3])
                    busy = user + system + nice
                    total = busy + idle
                    return busy, total
            except Exception:
                return None
        elif sys.platform.startswith("linux"):
            try:
                first = Path("/proc/stat").read_text(encoding="utf-8").splitlines()[0].split()
                if first and first[0] == "cpu":
                    vals = [int(v) for v in first[1:9]]
                    idle = vals[3] + (vals[4] if len(vals) > 4 else 0)
                    total = sum(vals)
                    return max(0, total - idle), total
            except Exception:
                return None
        return None

    def sample(self) -> float | None:
        cur = self._read_busy_total()
        if cur is None:
            return self._last_pct
        if self._prev is None:
            self._prev = cur
            return self._last_pct
        d_busy = cur[0] - self._prev[0]
        d_total = cur[1] - self._prev[1]
        self._prev = cur
        if d_total > 0:
            self._last_pct = round(max(0.0, min(100.0, (d_busy / d_total) * 100.0)), 1)
        return self._last_pct


_CPU_SAMPLER = _KernelCpuSampler()
_LAST_FOCUSED_PROCS: dict[str, dict[str, Any]] | None = None


def collect_cpu_and_proc_counts() -> tuple[dict[str, Any], dict[str, dict[str, Any]]]:
    global _LAST_FOCUSED_PROCS
    cores = os.cpu_count() or 1
    if sys.platform.startswith("linux"):
        try:
            parts = Path("/proc/loadavg").read_text(encoding="utf-8").split()
            load_1m, load_5m, load_15m = float(parts[0]), float(parts[1]), float(parts[2])
        except Exception:
            load_1m = load_5m = load_15m = 0.0
    elif sys.platform == "win32":
        load_1m = load_5m = load_15m = 0.0
    else:
        load_out = run_cmd(["/usr/sbin/sysctl", "-n", "vm.loadavg"])
        loads = re.findall(r"[\d.]+", load_out)
        load_1m = float(loads[0]) if len(loads) > 0 else 0.0
        load_5m = float(loads[1]) if len(loads) > 1 else 0.0
        load_15m = float(loads[2]) if len(loads) > 2 else 0.0

    kernel_cpu = _CPU_SAMPLER.sample()

    ps_out = "" if sys.platform == "win32" else run_cmd(["ps", "-axo", "pid=,pcpu=,rss=,args="], timeout=4.0)
    total_cpu = 0.0
    focused: dict[str, dict[str, Any]] = {
        "antigravity": {"count": 0, "cpu": 0.0, "mem_mb": 0.0},
        "codex": {"count": 0, "cpu": 0.0, "mem_mb": 0.0},
        "claude": {"count": 0, "cpu": 0.0, "mem_mb": 0.0},
        "rex": {"count": 0, "cpu": 0.0, "mem_mb": 0.0},
    }

    if ps_out:
        for line in ps_out.splitlines():
            parts = line.strip().split(None, 3)
            if len(parts) < 4:
                continue
            _, cpu_s, rss_s, args = parts
            try:
                cpu = float(cpu_s)
                rss_kb = int(rss_s)
            except ValueError:
                continue
            total_cpu += cpu
            if "flippulse_agent.py" in args or "Crashpad" in args:
                continue

            key = None
            if re.search(r"\bantigravity\b|/agy(?:\s|$)", args):
                key = "antigravity"
            elif re.search(r"/codex(?:-code-mode-host)?\b|\bcodex\s+(?:app-server|exec)\b", args):
                key = "codex"
            elif re.search(r"/Claude\.app/Contents/MacOS/Claude\b|(?:^|/|\s)claude(?:\s|$)", args) and "Helper" not in args:
                key = "claude"
            elif re.search(r"/Rex\.app/Contents/MacOS/Rex\b|\brex server run\b", args):
                key = "rex"

            if key:
                focused[key]["count"] += 1
                focused[key]["cpu"] += cpu
                focused[key]["mem_mb"] += rss_kb / 1024.0
        _LAST_FOCUSED_PROCS = focused
    elif _LAST_FOCUSED_PROCS is not None:
        focused = {k: dict(v) for k, v in _LAST_FOCUSED_PROCS.items()}

    usage_pct = kernel_cpu if kernel_cpu is not None else round(min(100.0, total_cpu / cores), 1)

    cpu_info = {
        "cores": cores,
        "usage_percent": usage_pct,
        "load_1m": round(load_1m, 2),
        "load_5m": round(load_5m, 2),
        "load_15m": round(load_15m, 2),
    }
    return cpu_info, focused


def parse_iso_reset_short(iso_str: str | None) -> str:
    if not iso_str:
        return ""
    try:
        s = str(iso_str).strip().replace("Z", "+00:00")
        dt = datetime.fromisoformat(s)
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=timezone.utc)
        delta = int(dt.timestamp() - time.time())
        return format_duration_short(delta)
    except Exception:
        return ""


def _find_agy_bin() -> str:
    candidates = [
        shutil.which("agy") or "",
        "/opt/homebrew/bin/agy",
        "/usr/local/bin/agy",
        str(Path.home() / ".gemini" / "bin" / "agy"),
        str(Path.home() / ".local" / "bin" / "agy"),
    ]
    for c in candidates:
        if c and os.path.exists(c):
            return c
    return ""


def fetch_antigravity_live_quotas() -> tuple[dict[str, Any], dict[str, Any]]:
    """
    Runs `agy usage --json` and returns:
      (antigravity_gemini_quota, antigravity_3p_claude_quota)
    """
    agy_q: dict[str, Any] = {}
    claude_3p_q: dict[str, Any] = {}
    agy_bin = _find_agy_bin()
    if not agy_bin:
        return agy_q, claude_3p_q
    raw = run_cmd([agy_bin, "usage", "--json"], timeout=12.0)
    if not raw:
        return agy_q, claude_3p_q
    try:
        idx = raw.find("{")
        if idx > 0:
            raw = raw[idx:]
        data = json.loads(raw)
        groups = ((data.get("command") or {}).get("data") or {}).get("groups") or []
        for g in groups:
            gname = str(g.get("name") or "").lower()
            buckets = g.get("buckets") or []
            weekly_rem: float | None = None
            weekly_reset = ""
            five_h_rem: float | None = None
            five_h_reset = ""
            for b in buckets:
                win = str(b.get("window") or b.get("id") or "").lower()
                frac = b.get("remaining_fraction")
                if frac is None:
                    continue
                pct = max(0.0, min(100.0, round(float(frac) * 100.0, 1)))
                rst = parse_iso_reset_short(b.get("reset_time"))
                if "week" in win or "7d" in win:
                    weekly_rem = pct
                    weekly_reset = rst
                elif "5h" in win or "hour" in win:
                    five_h_rem = pct
                    five_h_reset = rst

            target = claude_3p_q if ("claude" in gname or "3p" in gname) else agy_q
            if weekly_rem is not None:
                target["weekly_remaining_percent"] = weekly_rem
                target["weekly_label"] = f"周 {round(weekly_rem)}%"
                target["weekly_reset"] = weekly_reset
            if five_h_rem is not None:
                target["five_hour_remaining_percent"] = five_h_rem
                target["monthly_label"] = f"5h {round(five_h_rem)}%"
                target["five_hour_reset"] = five_h_reset
            primary = weekly_rem if weekly_rem is not None else five_h_rem
            if primary is not None:
                target["remaining_percent"] = primary
                target["reset_label"] = weekly_reset or five_h_reset
                parts = []
                if weekly_rem is not None:
                    parts.append(f"周{round(weekly_rem)}%")
                if five_h_rem is not None:
                    parts.append(f"5h {round(five_h_rem)}%")
                target["sub_label"] = " · ".join(parts)
                target["source"] = "agy-3p" if target is claude_3p_q else "agy"
    except Exception:
        pass
    return agy_q, claude_3p_q


def fetch_codex_live_usage() -> dict[str, Any]:
    """Queries live ChatGPT Codex usage (`wham/usage`) via ~/.codex/auth.json."""
    out: dict[str, Any] = {}
    auth_path = Path.home() / ".codex" / "auth.json"
    if not auth_path.exists():
        return out
    try:
        auth = json.loads(auth_path.read_text(encoding="utf-8", errors="ignore"))
        tokens = auth.get("tokens") if isinstance(auth.get("tokens"), dict) else {}
        access_token = str(tokens.get("access_token") or "").strip()
        account_id = str(tokens.get("account_id") or "").strip()
        if not access_token:
            return out
        headers = {
            "Authorization": f"Bearer {access_token}",
            "User-Agent": "codex-cli",
        }
        if account_id:
            headers["ChatGPT-Account-Id"] = account_id
        req = urllib.request.Request("https://chatgpt.com/backend-api/wham/usage", headers=headers)
        with urllib.request.urlopen(req, timeout=6.0) as resp:
            if resp.status != 200:
                return out
            data = json.loads(resp.read().decode("utf-8", errors="ignore"))

        rl = data.get("rate_limit") or {}
        windows = [w for w in (rl.get("primary_window"), rl.get("secondary_window")) if isinstance(w, dict)]
        weekly_rem: float | None = None
        weekly_reset = ""
        monthly_rem: float | None = None
        five_h_rem: float | None = None
        fallback_rem: float | None = None
        fallback_reset = ""

        for w in windows:
            used = w.get("used_percent")
            if used is None:
                continue
            rem = max(0.0, min(100.0, round(100.0 - float(used), 1)))
            secs = int(w.get("limit_window_seconds") or 0)
            rst = format_duration_short(int(w.get("reset_after_seconds") or 0))
            if not rst and w.get("reset_at"):
                rst = format_duration_short(int(w["reset_at"]) - int(time.time()))
            if secs >= 86400 * 25:
                monthly_rem = rem
            elif secs >= 86400 * 4:
                weekly_rem = rem
                weekly_reset = rst
            elif secs > 0:
                five_h_rem = rem
                if not fallback_reset:
                    fallback_reset = rst
            if fallback_rem is None:
                fallback_rem = rem
                if not fallback_reset:
                    fallback_reset = rst

        credits = data.get("credits") or {}
        bal_f: float | None = None
        if credits.get("balance") is not None:
            try:
                bal_f = round(float(credits["balance"]), 2)
                out["credits_usd"] = bal_f
            except (TypeError, ValueError):
                pass

        if weekly_rem is not None:
            out["weekly_remaining_percent"] = weekly_rem
            out["weekly_label"] = f"周 {round(weekly_rem)}%"
            out["weekly_reset"] = weekly_reset
        elif fallback_rem is not None:
            out["weekly_remaining_percent"] = fallback_rem
            out["weekly_label"] = f"周 {round(fallback_rem)}%"
            out["weekly_reset"] = fallback_reset

        if monthly_rem is not None:
            out["monthly_remaining_percent"] = monthly_rem
            out["monthly_label"] = f"月 {round(monthly_rem)}%"
        elif bal_f is not None:
            out["monthly_label"] = f"月 ${bal_f:.0f}"
        elif five_h_rem is not None:
            out["monthly_label"] = f"5h {round(five_h_rem)}%"

        primary = weekly_rem if weekly_rem is not None else (monthly_rem if monthly_rem is not None else fallback_rem)
        if primary is not None:
            out["remaining_percent"] = primary
            out["reset_label"] = weekly_reset or fallback_reset
            parts = []
            if out.get("weekly_label"):
                parts.append(str(out["weekly_label"]).replace(" ", ""))
            if out.get("monthly_label"):
                parts.append(str(out["monthly_label"]).replace(" ", ""))
            out["sub_label"] = " · ".join(parts)
            out["plan"] = str(data.get("plan_type") or "")
            out["source"] = "wham"
    except Exception:
        pass
    return out


def _read_claude_oauth_token() -> tuple[str, str]:
    """Reads Claude Code OAuth accessToken & plan from macOS Keychain or ~/.claude/.credentials.json."""
    if sys.platform == "darwin":
        raw = run_cmd(["security", "find-generic-password", "-s", "Claude Code-credentials", "-w"], timeout=2.0)
        if raw:
            try:
                d = json.loads(raw)
                oa = d.get("claudeAiOauth") if isinstance(d.get("claudeAiOauth"), dict) else {}
                tok = str(oa.get("accessToken") or "").strip()
                plan = str(oa.get("subscriptionType") or "").strip()
                if tok:
                    return tok, plan
            except Exception:
                pass
    cred_path = Path.home() / ".claude" / ".credentials.json"
    if cred_path.exists():
        try:
            d = json.loads(cred_path.read_text(encoding="utf-8", errors="ignore"))
            oa = d.get("claudeAiOauth") if isinstance(d.get("claudeAiOauth"), dict) else {}
            tok = str(oa.get("accessToken") or "").strip()
            plan = str(oa.get("subscriptionType") or "").strip()
            if tok:
                return tok, plan
        except Exception:
            pass
    return "", ""


def fetch_claude_live_usage() -> dict[str, Any]:
    """Queries official Anthropic OAuth usage endpoint (`five_hour`, `seven_day`, `extra_usage`)."""
    out: dict[str, Any] = {}
    tok, plan = _read_claude_oauth_token()
    if not tok:
        return out
    try:
        req = urllib.request.Request(
            "https://api.anthropic.com/api/oauth/usage",
            headers={
                "Authorization": f"Bearer {tok}",
                "anthropic-beta": "oauth-2025-04-20",
                "User-Agent": "claude-code/2.1.0",
            },
        )
        with urllib.request.urlopen(req, timeout=6.0) as resp:
            if resp.status != 200:
                return out
            data = json.loads(resp.read().decode("utf-8", errors="ignore"))

        seven = data.get("seven_day") if isinstance(data.get("seven_day"), dict) else {}
        five = data.get("five_hour") if isinstance(data.get("five_hour"), dict) else {}
        extra = data.get("extra_usage") if isinstance(data.get("extra_usage"), dict) else {}

        weekly_rem: float | None = None
        weekly_reset = ""
        if seven.get("utilization") is not None:
            weekly_rem = max(0.0, min(100.0, round(100.0 - float(seven["utilization"]), 1)))
            weekly_reset = parse_iso_reset_short(seven.get("resets_at"))
            out["weekly_remaining_percent"] = weekly_rem
            out["weekly_label"] = f"周 {round(weekly_rem)}%"
            out["weekly_reset"] = weekly_reset

        monthly_rem: float | None = None
        if extra.get("is_enabled"):
            if extra.get("utilization") is not None:
                monthly_rem = max(0.0, min(100.0, round(100.0 - float(extra["utilization"]), 1)))
                out["monthly_remaining_percent"] = monthly_rem
                out["monthly_label"] = f"月 {round(monthly_rem)}%"
            elif extra.get("monthly_limit") and extra.get("used_credits") is not None:
                lim = float(extra["monthly_limit"])
                used = float(extra["used_credits"])
                if lim > 0:
                    monthly_rem = max(0.0, min(100.0, round((1.0 - used / lim) * 100.0, 1)))
                    out["monthly_remaining_percent"] = monthly_rem
                    out["monthly_label"] = f"月 {round(monthly_rem)}%"

        if not out.get("monthly_label") and five.get("utilization") is not None:
            five_rem = max(0.0, min(100.0, round(100.0 - float(five["utilization"]), 1)))
            out["monthly_label"] = f"5h {round(five_rem)}%"
            if weekly_rem is None:
                weekly_rem = five_rem

        primary = weekly_rem if weekly_rem is not None else monthly_rem
        if primary is not None:
            out["remaining_percent"] = primary
            out["reset_label"] = weekly_reset
            parts = []
            if out.get("weekly_label"):
                parts.append(str(out["weekly_label"]).replace(" ", ""))
            if out.get("monthly_label"):
                parts.append(str(out["monthly_label"]).replace(" ", ""))
            out["sub_label"] = " · ".join(parts)
            out["plan"] = plan
            out["source"] = "anthropic-oauth"
    except Exception:
        pass
    return out


class _LiveQuotaCache:
    """Non-blocking background quota poller (60s TTL) for Antigravity, Codex, and Claude."""

    def __init__(self, ttl_sec: float = 60.0) -> None:
        self._ttl = ttl_sec
        self._lock = threading.Lock()
        self._data: dict[str, dict[str, Any]] = {"antigravity": {}, "codex": {}, "claude": {}}
        self._started = False

    def start(self) -> None:
        if self._started:
            return
        self._started = True
        threading.Thread(target=self._loop, daemon=True).start()

    def _poll_once(self) -> None:
        agy_q, claude_3p_q = fetch_antigravity_live_quotas()
        codex_q = fetch_codex_live_usage()
        claude_oauth_q = fetch_claude_live_usage()
        # Use official Anthropic OAuth when available; otherwise fall back to Antigravity's Claude & GPT weekly bucket
        claude_final = claude_oauth_q if claude_oauth_q.get("remaining_percent") is not None else claude_3p_q
        with self._lock:
            if agy_q:
                self._data["antigravity"] = agy_q
            if codex_q:
                self._data["codex"] = codex_q
            if claude_final:
                self._data["claude"] = claude_final

    def _loop(self) -> None:
        while True:
            try:
                self._poll_once()
            except Exception:
                pass
            time.sleep(self._ttl)

    def get(self, qid: str) -> dict[str, Any]:
        with self._lock:
            return dict(self._data.get(qid) or {})


_LIVE_QUOTA_CACHE = _LiveQuotaCache(ttl_sec=60.0)


def collect_codex_quota_and_sessions() -> tuple[dict[str, Any], list[dict[str, Any]]]:
    quota: dict[str, Any] = {
        "remaining_percent": None,
        "weekly_remaining_percent": None,
        "weekly_label": "",
        "weekly_reset": "",
        "monthly_remaining_percent": None,
        "monthly_label": "",
        "sub_label": "",
        "reset_label": "",
        "credits_usd": None,
        "plan": "",
    }
    live_codex = _LIVE_QUOTA_CACHE.get("codex")
    if live_codex:
        quota.update(live_codex)
    sessions: list[dict[str, Any]] = []

    base = Path.home() / ".codex" / "sessions"
    if not base.exists():
        return quota, sessions

    files = sorted(glob.glob(str(base / "*" / "*" / "*" / "*.jsonl")))
    now = time.time()

    # Extract latest rate_limits from newest rollout files as fallback if live API didn't populate
    if quota["remaining_percent"] is None:
        for fpath in reversed(files[-8:]):
            try:
                with open(fpath, "r", encoding="utf-8", errors="ignore") as f:
                    lines = f.readlines()
                for line in reversed(lines[-250:]):
                    if "rate_limits" not in line:
                        continue
                    obj = json.loads(line)
                    payload = obj.get("payload", obj)
                    rl = payload.get("rate_limits") if isinstance(payload, dict) else None
                    if not isinstance(rl, dict):
                        continue
                    primary = rl.get("primary") or {}
                    secondary = rl.get("secondary") or {}
                    used_pct = primary.get("used_percent")
                    if used_pct is not None:
                        rem = max(0.0, min(100.0, round(100.0 - float(used_pct), 1)))
                        quota["remaining_percent"] = rem
                        resets_at = primary.get("resets_at")
                        if resets_at:
                            quota["reset_label"] = format_duration_short(int(resets_at) - int(now))
                        win_min = int(primary.get("window_minutes") or 0)
                        if win_min >= 5000:
                            quota["weekly_remaining_percent"] = rem
                            quota["weekly_label"] = f"周 {round(rem)}%"
                            quota["weekly_reset"] = quota["reset_label"]
                        elif isinstance(secondary, dict) and secondary.get("used_percent") is not None:
                            sec_rem = max(0.0, min(100.0, round(100.0 - float(secondary["used_percent"]), 1)))
                            quota["weekly_remaining_percent"] = sec_rem
                            quota["weekly_label"] = f"周 {round(sec_rem)}%"
                        else:
                            quota["weekly_remaining_percent"] = rem
                            quota["weekly_label"] = f"周 {round(rem)}%"
                        credits = rl.get("credits") or {}
                        bal = credits.get("balance")
                        if bal is not None:
                            try:
                                bal_f = float(bal)
                                quota["credits_usd"] = round(bal_f, 2)
                                quota["monthly_label"] = f"月 ${bal_f:.0f}"
                            except ValueError:
                                pass
                        if rl.get("plan_type"):
                            quota["plan"] = str(rl["plan_type"])
                        parts = [p.replace(" ", "") for p in (quota["weekly_label"], quota["monthly_label"]) if p]
                        quota["sub_label"] = " · ".join(parts) if parts else (quota["reset_label"] or quota["plan"])
                        break
                if quota["remaining_percent"] is not None:
                    break
            except Exception:
                continue

    # Collect recent/active Codex sessions
    for fpath in reversed(files[-3:]):
        try:
            st = os.stat(fpath)
            age = int(now - st.st_mtime)
            is_running = age < 180
            if age > 86400:
                continue
            title = Path(fpath).stem.split("-")[-1][:8]
            with open(fpath, "r", encoding="utf-8", errors="ignore") as f:
                first_line = f.readline()
                if first_line:
                    meta = json.loads(first_line).get("payload", {})
                    cwd = meta.get("cwd", "")
                    if cwd:
                        title = Path(cwd).name or title
            sessions.append(
                {
                    "id": f"codex-{Path(fpath).stem[-8:]}",
                    "icon": "codex",
                    "agent": "Codex",
                    "title": title,
                    "status": "running" if is_running else "idle",
                    "metric": "live" if is_running else format_duration_short(age) + " ago",
                    "progress": None,
                    "updated_at": int(st.st_mtime),
                }
            )
        except Exception:
            continue

    return quota, sessions


def collect_antigravity_sessions() -> tuple[int, list[dict[str, Any]]]:
    db_path = Path.home() / ".gemini" / "antigravity-cli" / "conversation_summaries.db"
    if not db_path.exists():
        return 0, []

    sessions: list[dict[str, Any]] = []
    running_count = 0
    try:
        conn = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True, timeout=1.0)
        cur = conn.cursor()
        cur.execute(
            """
            SELECT conversation_id, title, status, not_fully_idle, step_count, last_modified_time
            FROM conversation_summaries
            WHERE killed = 0
            ORDER BY last_modified_time DESC
            LIMIT 5
            """
        )
        rows = cur.fetchall()
        conn.close()
        for cid, title, status, not_idle, steps, _ in rows:
            is_running = ("RUNNING" in str(status).upper()) or bool(not_idle)
            if is_running:
                running_count += 1
            clean_title = (title or "Antigravity Session").strip()
            sessions.append(
                {
                    "id": f"agy-{str(cid)[:8]}",
                    "icon": "antigravity",
                    "agent": "Antigravity",
                    "title": clean_title[:42],
                    "status": "running" if is_running else "idle",
                    "metric": f"{steps} stp",
                    "progress": None,
                    "updated_at": int(time.time()),
                }
            )
    except Exception:
        pass
    return running_count, sessions


def collect_claude_sessions() -> tuple[int, list[dict[str, Any]]]:
    sessions_dir = Path.home() / ".claude" / "sessions"
    sessions: list[dict[str, Any]] = []
    running = 0
    now = time.time()
    if sessions_dir.exists():
        for p in sorted(sessions_dir.iterdir(), key=lambda x: x.stat().st_mtime, reverse=True)[:3]:
            try:
                st = p.stat()
                age = int(now - st.st_mtime)
                active = age < 300
                if active:
                    running += 1
                title = p.stem[:24]
                if p.is_file() and p.suffix == ".json":
                    data = json.loads(p.read_text(encoding="utf-8", errors="ignore"))
                    cwd = data.get("cwd") or data.get("project") or ""
                    if cwd:
                        title = Path(cwd).name
                sessions.append(
                    {
                        "id": f"claude-{p.stem[:8]}",
                        "icon": "claude",
                        "agent": "Claude",
                        "title": title,
                        "status": "running" if active else "idle",
                        "metric": "live" if active else format_duration_short(age) + " ago",
                        "progress": None,
                        "updated_at": int(st.st_mtime),
                    }
                )
            except Exception:
                continue
    return running, sessions


def collect_rex_sessions() -> tuple[dict[str, Any], list[dict[str, Any]]]:
    rex_bin = shutil.which("rex") or "/opt/homebrew/bin/rex"
    if not os.path.exists(rex_bin):
        return {"available": False, "session_count": 0, "block_count": 0}, []

    sess_raw = run_cmd([rex_bin, "--autostart=false", "ls", "--json"], timeout=1.5)
    blocks_raw = run_cmd([rex_bin, "--autostart=false", "block", "list", "--json"], timeout=1.5)

    sessions: list[dict[str, Any]] = []
    block_count = 0
    try:
        if blocks_raw:
            block_count = len(json.loads(blocks_raw).get("blocks", []))
    except Exception:
        pass

    try:
        if sess_raw:
            for s in json.loads(sess_raw).get("sessions", [])[:3]:
                label = str(s.get("label", "Shell"))
                sessions.append(
                    {
                        "id": f"rex-{str(s.get('session_id', ''))[-8:]}",
                        "icon": "rex",
                        "agent": "Rex",
                        "title": f"Rex · {label}",
                        "status": "running" if block_count > 0 else "idle",
                        "metric": f"{block_count}B",
                        "progress": None,
                        "updated_at": int(time.time()),
                    }
                )
    except Exception:
        pass

    info = {
        "available": bool(sessions or block_count),
        "session_count": len(sessions),
        "block_count": block_count,
    }
    return info, sessions


class JsonStore:
    def __init__(self, path: Path) -> None:
        self._path = path
        self._lock = threading.Lock()
        self._data: dict[str, Any] = {}
        self._load()

    def _load(self) -> None:
        if not self._path.exists():
            return
        try:
            raw = json.loads(self._path.read_text(encoding="utf-8"))
            if isinstance(raw, dict):
                self._data = raw
        except Exception:
            self._data = {}

    def _save(self) -> None:
        try:
            self._path.parent.mkdir(parents=True, exist_ok=True)
            self._path.write_text(json.dumps(self._data, ensure_ascii=False, indent=2), encoding="utf-8")
        except Exception:
            pass

    def upsert(self, key: str, value: dict[str, Any]) -> dict[str, Any]:
        with self._lock:
            self._data[key] = value
            self._save()
            return value

    def delete(self, key: str) -> bool:
        with self._lock:
            ok = self._data.pop(key, None) is not None
            if ok:
                self._save()
            return ok

    def clear(self) -> None:
        with self._lock:
            self._data.clear()
            self._save()

    def snapshot(self) -> dict[str, Any]:
        with self._lock:
            return dict(self._data)


class TelemetryCollector:
    def __init__(self, task_store: JsonStore, quota_store: JsonStore) -> None:
        self._task_store = task_store
        self._quota_store = quota_store
        self._lock = threading.Lock()
        self._snapshot: dict[str, Any] = {}
        self._tailscale_ip = detect_tailscale_ip()
        self._hostname = socket.gethostname().removesuffix(".local")
        _LIVE_QUOTA_CACHE.start()
        self.refresh()
        threading.Thread(target=self._loop, daemon=True).start()

    def _loop(self) -> None:
        tick = 0
        while True:
            time.sleep(POLL_INTERVAL_SEC)
            tick += 1
            if tick % 20 == 0:
                ip = detect_tailscale_ip()
                if ip:
                    self._tailscale_ip = ip
            try:
                self.refresh()
            except Exception:
                pass

    def refresh(self) -> dict[str, Any]:
        memory = collect_memory()
        disk = collect_disk()
        cpu, procs = collect_cpu_and_proc_counts()
        codex_q, codex_sessions = collect_codex_quota_and_sessions()
        agy_running, agy_sessions = collect_antigravity_sessions()
        claude_running, claude_sessions = collect_claude_sessions()
        rex_info, rex_sessions = collect_rex_sessions()

        quota_overrides = self._quota_store.snapshot()

        def merge_quota(
            qid: str,
            name: str,
            auto_q: dict[str, Any],
            active_count: int,
            proc_info: dict[str, Any],
        ) -> dict[str, Any]:
            ov = quota_overrides.get(qid) if isinstance(quota_overrides.get(qid), dict) else {}
            weekly_rem = ov.get("weekly_remaining_percent")
            if weekly_rem is None:
                weekly_rem = auto_q.get("weekly_remaining_percent")
            monthly_rem = ov.get("monthly_remaining_percent")
            if monthly_rem is None:
                monthly_rem = auto_q.get("monthly_remaining_percent")
            rem = ov.get("remaining_percent")
            if rem is None:
                rem = auto_q.get("remaining_percent")
            if rem is None:
                rem = weekly_rem if weekly_rem is not None else monthly_rem

            weekly_label = str(ov.get("weekly_label") or auto_q.get("weekly_label") or "")
            if not weekly_label and weekly_rem is not None:
                weekly_label = f"周 {round(float(weekly_rem))}%"
            monthly_label = str(ov.get("monthly_label") or auto_q.get("monthly_label") or "")
            if not monthly_label and monthly_rem is not None:
                monthly_label = f"月 {round(float(monthly_rem))}%"
            weekly_reset = str(ov.get("weekly_reset") or auto_q.get("weekly_reset") or "")
            reset_label = str(ov.get("reset_label") or auto_q.get("reset_label") or weekly_reset or "")
            sub = str(ov.get("sub_label") or auto_q.get("sub_label") or "")
            if not sub:
                parts = [p.replace(" ", "") for p in (weekly_label, monthly_label) if p]
                if parts:
                    sub = " · ".join(parts)
                elif active_count > 0:
                    sub = f"{active_count} active"
                elif proc_info["count"] > 0:
                    sub = f"{round(proc_info['mem_mb'])}MB"
                else:
                    sub = "standby"
            status = "active" if (active_count > 0 or proc_info["cpu"] >= 2.0) else ("running" if proc_info["count"] > 0 else "idle")
            return {
                "id": qid,
                "name": name,
                "remaining_percent": rem,
                "weekly_remaining_percent": weekly_rem,
                "weekly_label": weekly_label,
                "weekly_reset": weekly_reset,
                "monthly_remaining_percent": monthly_rem,
                "monthly_label": monthly_label,
                "source": str(ov.get("source") or auto_q.get("source") or ""),
                "status": status,
                "sub_label": sub,
                "reset_label": reset_label,
                "active_count": active_count,
                "cpu_pct": round(proc_info["cpu"], 1),
                "mem_mb": round(proc_info["mem_mb"]),
            }

        agy_q = _LIVE_QUOTA_CACHE.get("antigravity")
        claude_q = _LIVE_QUOTA_CACHE.get("claude")
        ai_quotas = [
            merge_quota(
                "antigravity",
                "Antigravity",
                agy_q,
                agy_running,
                procs["antigravity"],
            ),
            merge_quota(
                "codex",
                "Codex",
                codex_q,
                sum(1 for s in codex_sessions if s["status"] == "running"),
                procs["codex"],
            ),
            merge_quota(
                "claude",
                "Claude",
                claude_q,
                claude_running,
                procs["claude"],
            ),
        ]

        # Build prioritized sessions feed (pushed tasks first, then active Antigravity/Codex/Claude/Rex)
        pushed_tasks = []
        now = int(time.time())
        for tid, t in self._task_store.snapshot().items():
            if t.get("status") == "done" and now - int(t.get("updated_at", now)) > 7200:
                continue
            agent_low = str(t.get("agent", "ai")).lower()
            icon = "antigravity" if "anti" in agent_low or "agy" in agent_low else (
                "codex" if "codex" in agent_low else (
                    "claude" if "claude" in agent_low else (
                        "rex" if "rex" in agent_low else "terminal"
                    )
                )
            )
            pushed_tasks.append(
                {
                    "id": tid,
                    "icon": icon,
                    "agent": str(t.get("agent", "AI")),
                    "title": str(t.get("title", "Task"))[:44],
                    "status": str(t.get("status", "running")),
                    "metric": f"{t['progress']}%" if t.get("progress") is not None else str(t.get("detail", ""))[:12],
                    "progress": t.get("progress"),
                    "updated_at": int(t.get("updated_at", now)),
                    "source": "push",
                }
            )

        auto_sessions = []
        for s in agy_sessions[:2] + codex_sessions[:2] + claude_sessions[:2] + rex_sessions[:2]:
            s_copy = dict(s)
            s_copy["source"] = "auto"
            auto_sessions.append(s_copy)

        all_sessions = pushed_tasks + auto_sessions
        all_sessions.sort(
            key=lambda s: (
                0 if s.get("source") == "push" else 1,
                STATUS_PRIORITY.get(str(s.get("status", "idle")), 9),
                -int(s.get("updated_at", 0)),
            )
        )

        snap = {
            "version": 2,
            "timestamp": now,
            "host": {
                "name": self._hostname,
                "tailscale_ip": self._tailscale_ip,
                "lan_ip": detect_lan_ip(),
                "uptime_sec": collect_uptime_sec(),
            },
            "memory": memory,
            "cpu": cpu,
            "disk": disk,
            "rex": rex_info,
            "ai_quotas": ai_quotas,
            "sessions": all_sessions[:8],
            "summary": {
                "agents_active": sum(1 for q in ai_quotas if q["status"] == "active"),
                "sessions_running": sum(1 for s in all_sessions if s["status"] == "running"),
                "sessions_waiting": sum(1 for s in all_sessions if s["status"] == "waiting"),
                "sessions_error": sum(1 for s in all_sessions if s["status"] == "error"),
            },
        }
        with self._lock:
            self._snapshot = snap
        return snap

    def get_snapshot(self) -> dict[str, Any]:
        with self._lock:
            return dict(self._snapshot)


def make_handler(collector: TelemetryCollector, task_store: JsonStore, quota_store: JsonStore, token: str):
    class FlipPulseHandler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: Any) -> None:
            return

        def _check_auth(self) -> bool:
            if not token:
                return True
            return self.headers.get("Authorization", "") == f"Bearer {token}"

        def _send_json(self, code: int, payload: Any) -> None:
            raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(raw)

        def _read_json(self) -> dict[str, Any] | None:
            length = int(self.headers.get("Content-Length", "0") or "0")
            if length > 65536:
                self._send_json(413, {"error": "payload_too_large"})
                return None
            raw = self.rfile.read(length) if length > 0 else b"{}"
            try:
                data = json.loads(raw.decode("utf-8"))
                if not isinstance(data, dict):
                    raise ValueError("JSON object expected")
                return data
            except Exception as exc:
                self._send_json(400, {"error": f"invalid_json: {exc}"})
                return None

        def do_GET(self) -> None:
            path = urlparse(self.path).path
            if path == "/healthz":
                self._send_json(200, {"ok": True, "version": 2, "ts": int(time.time())})
                return
            if not self._check_auth():
                self._send_json(401, {"error": "unauthorized"})
                return
            if path == "/api/status":
                self._send_json(200, collector.get_snapshot())
                return
            if path == "/api/tasks":
                self._send_json(200, {"tasks": list(task_store.snapshot().values())})
                return
            if path == "/api/quotas":
                self._send_json(200, {"quotas": quota_store.snapshot()})
                return
            self._send_json(404, {"error": "not_found"})

        def do_POST(self) -> None:
            if not self._check_auth():
                self._send_json(401, {"error": "unauthorized"})
                return
            path = urlparse(self.path).path
            if path == "/api/tasks/clear":
                task_store.clear()
                collector.refresh()
                self._send_json(200, {"ok": True})
                return
            if path == "/api/refresh":
                self._send_json(200, collector.refresh())
                return
            if path == "/api/tasks":
                data = self._read_json()
                if data is None:
                    return
                tid = str(data.get("id") or f"task-{int(time.time() * 1000)}")
                status = str(data.get("status") or "running").lower()
                if status not in STATUS_PRIORITY:
                    status = "running"
                progress = data.get("progress")
                if progress is not None:
                    try:
                        progress = max(0, min(100, int(progress)))
                    except (TypeError, ValueError):
                        progress = None
                entry = task_store.upsert(
                    tid,
                    {
                        "id": tid,
                        "title": str(data.get("title") or "Untitled Task")[:64],
                        "agent": str(data.get("agent") or "Claude")[:20],
                        "status": status,
                        "progress": progress,
                        "detail": str(data.get("detail") or "")[:64],
                        "updated_at": int(time.time()),
                    },
                )
                collector.refresh()
                self._send_json(200, {"ok": True, "task": entry})
                return
            if path == "/api/quotas":
                data = self._read_json()
                if data is None:
                    return
                qid = str(data.get("id") or "").lower().strip()
                if qid not in {"antigravity", "codex", "claude"}:
                    self._send_json(400, {"error": "id must be antigravity, codex, or claude"})
                    return
                rem = data.get("remaining_percent")
                if rem is not None:
                    rem = max(0.0, min(100.0, round(float(rem), 1)))
                w_rem = data.get("weekly_remaining_percent")
                if w_rem is not None:
                    w_rem = max(0.0, min(100.0, round(float(w_rem), 1)))
                m_rem = data.get("monthly_remaining_percent")
                if m_rem is not None:
                    m_rem = max(0.0, min(100.0, round(float(m_rem), 1)))
                entry = quota_store.upsert(
                    qid,
                    {
                        "remaining_percent": rem,
                        "weekly_remaining_percent": w_rem,
                        "weekly_label": str(data.get("weekly_label") or "")[:20],
                        "monthly_remaining_percent": m_rem,
                        "monthly_label": str(data.get("monthly_label") or "")[:20],
                        "sub_label": str(data.get("sub_label") or "")[:28],
                        "reset_label": str(data.get("reset_label") or "")[:16],
                        "source": "push",
                        "updated_at": int(time.time()),
                    },
                )
                collector.refresh()
                self._send_json(200, {"ok": True, "quota": entry})
                return
            self._send_json(404, {"error": "not_found"})

        def do_DELETE(self) -> None:
            if not self._check_auth():
                self._send_json(401, {"error": "unauthorized"})
                return
            path = urlparse(self.path).path
            if path.startswith("/api/tasks/"):
                ok = task_store.delete(path[len("/api/tasks/"):])
                collector.refresh()
                self._send_json(200 if ok else 404, {"ok": ok})
                return
            if path.startswith("/api/quotas/"):
                ok = quota_store.delete(path[len("/api/quotas/"):])
                collector.refresh()
                self._send_json(200 if ok else 404, {"ok": ok})
                return
            self._send_json(404, {"error": "not_found"})

    return FlipPulseHandler


DISCOVERY_UDP_PORT = 9848
DISCOVERY_MAGIC = b"FLIPP_DISCOVER_V1"


def start_lan_discovery_responder(collector: TelemetryCollector, http_port: int) -> None:
    """Listens on UDP 9848 for FlipPulse LAN discovery probes and replies with host summary."""
    def _loop() -> None:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            if hasattr(socket, "SO_REUSEPORT"):
                try:
                    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
                except OSError:
                    pass
            sock.bind(("0.0.0.0", DISCOVERY_UDP_PORT))
        except OSError:
            sock.close()
            return

        while True:
            try:
                data, addr = sock.recvfrom(512)
                if not data or not data.startswith(DISCOVERY_MAGIC):
                    continue
                snap = collector.get_snapshot()
                host = snap.get("host", {})
                mem = snap.get("memory", {})
                cpu = snap.get("cpu", {})
                summary = snap.get("summary", {})
                reply = json.dumps(
                    {
                        "magic": "FLIPP_NODE_V1",
                        "host_name": host.get("name") or socket.gethostname(),
                        "tailscale_ip": host.get("tailscale_ip") or "",
                        "lan_ip": host.get("lan_ip") or detect_lan_ip(),
                        "port": http_port,
                        "ram_pct": mem.get("used_percent", 0.0),
                        "cpu_pct": cpu.get("usage_percent", 0.0),
                        "active_ai": summary.get("agents_active", 0),
                    },
                    ensure_ascii=False,
                ).encode("utf-8")
                sock.sendto(reply, addr)
            except Exception:
                time.sleep(0.2)

    t = threading.Thread(target=_loop, daemon=True)
    t.start()


def main() -> None:
    parser = argparse.ArgumentParser(description="FlipPulse Cross-Platform Telemetry, AI Quota & Session Daemon")
    parser.add_argument("--bind", "--host", dest="bind", default=os.environ.get("FLIP_PULSE_BIND", "0.0.0.0"))
    parser.add_argument("--port", type=int, default=int(os.environ.get("FLIP_PULSE_PORT", str(DEFAULT_PORT))))
    parser.add_argument("--token", default=os.environ.get("FLIP_PULSE_TOKEN", ""))
    args = parser.parse_args()

    bind_addr = args.bind
    if bind_addr == "tailscale":
        bind_addr = detect_tailscale_ip() or "127.0.0.1"

    task_store = JsonStore(TASKS_FILE)
    quota_store = JsonStore(QUOTAS_FILE)
    collector = TelemetryCollector(task_store, quota_store)
    start_lan_discovery_responder(collector, args.port)
    server = ThreadingHTTPServer((bind_addr, args.port), make_handler(collector, task_store, quota_store, args.token))
    ts_ip = detect_tailscale_ip()
    lan_ip = detect_lan_ip()
    print(
        f"FlipPulse v2 agent listening on http://{bind_addr}:{args.port} "
        f"(tailscale: {ts_ip or 'n/a'}, lan: {lan_ip or 'n/a'}, udp-discover: {DISCOVERY_UDP_PORT})",
        flush=True,
    )
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
