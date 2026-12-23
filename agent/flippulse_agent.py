#!/usr/bin/env python3
"""
FlipPulse Mac Telemetry & AI Agent Daemon.

Zero external dependencies (Python 3 stdlib only).
Serves Mac memory/CPU/pressure stats, live AI agent status (Rex, Codex, Raft,
Claude, Devin, Antigravity, Ollama, Cursor, etc.), and a push API for AI task
execution status over Tailscale.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import socket
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import urlparse


CONFIG_DIR = Path.home() / ".config" / "flippulse"
TASKS_FILE = CONFIG_DIR / "tasks.json"
DEFAULT_PORT = 9847
POLL_INTERVAL_SEC = 3.0

STATUS_PRIORITY = {"waiting": 0, "error": 1, "running": 2, "done": 3}

AGENT_RULES: list[dict[str, Any]] = [
    {
        "name": "Rex",
        "patterns": [r"/Rex\.app/Contents/MacOS/Rex\b", r"\brex server run\b"],
        "exclude": [r"rex-parent-exit-watchdog", r"logs --follow"],
    },
    {
        "name": "Codex",
        "patterns": [r"/codex(?:-code-mode-host)?\b", r"\bcodex app-server\b"],
        "exclude": [r"Crashpad"],
    },
    {
        "name": "Raft",
        "patterns": [r"/Raft Desktop\.app/Contents/MacOS/Raft Desktop\b", r"\braft-computer\b"],
        "exclude": [r"Helper", r"Crashpad"],
    },
    {
        "name": "Claude",
        "patterns": [r"/Claude\.app/Contents/MacOS/Claude\b", r"(?:^|/|\s)claude(?:\s|$)"],
        "exclude": [r"Helper", r"Crashpad"],
    },
    {
        "name": "Antigravity",
        "patterns": [r"\bantigravity\b", r"/agy(?:\s|$)"],
        "exclude": [r"Crashpad"],
    },
    {
        "name": "Devin",
        "patterns": [r"/Devin\.app/Contents/MacOS/Devin\b"],
        "exclude": [r"Helper", r"Crashpad"],
    },
    {
        "name": "Gemini",
        "patterns": [r"(?:^|/|\s)gemini(?:-cli)?(?:\s|$)"],
        "exclude": [r"antigravity"],
    },
    {
        "name": "Cursor",
        "patterns": [r"/Cursor\.app/Contents/MacOS/Cursor\b"],
        "exclude": [r"Helper", r"Crashpad", r"CursorUIViewService"],
    },
    {
        "name": "Ollama",
        "patterns": [r"\bollama\s+(?:serve|runner)\b"],
        "exclude": [],
    },
    {
        "name": "OpenCode",
        "patterns": [r"(?:^|/|\s)opencode(?:\s|$)"],
        "exclude": [],
    },
]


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


def collect_memory() -> dict[str, Any]:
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

    # Memory pressure level: 1 = normal, 2 = warn, 4 = critical
    level_raw = run_cmd(["/usr/sbin/sysctl", "-n", "kern.memorystatus_vm_pressure_level"])
    pressure_map = {"1": "normal", "2": "warn", "4": "critical"}
    pressure = pressure_map.get(level_raw, "normal")

    # Swap usage: "total = 2048.00M  used = 512.00M  free = 1536.00M ..."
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


def collect_uptime_sec() -> int:
    out = run_cmd(["/usr/sbin/sysctl", "-n", "kern.boottime"])
    m = re.search(r"sec\s*=\s*(\d+)", out)
    if m:
        return max(0, int(time.time()) - int(m.group(1)))
    return 0


def collect_processes_and_cpu() -> tuple[dict[str, Any], list[dict[str, Any]], list[dict[str, Any]]]:
    cores = os.cpu_count() or 1
    load_out = run_cmd(["/usr/sbin/sysctl", "-n", "vm.loadavg"])
    loads = re.findall(r"[\d.]+", load_out)
    load_1m = float(loads[0]) if len(loads) > 0 else 0.0
    load_5m = float(loads[1]) if len(loads) > 1 else 0.0
    load_15m = float(loads[2]) if len(loads) > 2 else 0.0

    ps_out = run_cmd(["ps", "-axo", "pid=,pcpu=,rss=,etime=,args="], timeout=2.5)
    total_cpu = 0.0
    agent_buckets: dict[str, dict[str, Any]] = {}
    auto_tasks: list[dict[str, Any]] = []
    raft_workers: list[str] = []

    for line in ps_out.splitlines():
        parts = line.strip().split(None, 4)
        if len(parts) < 5:
            continue
        pid_s, cpu_s, rss_s, etime_s, args = parts
        try:
            cpu = float(cpu_s)
            rss_kb = int(rss_s)
        except ValueError:
            continue
        total_cpu += cpu

        if "flippulse_agent.py" in args:
            continue

        # Detect Raft background worker tasks
        m_raft_run = re.search(r"raft-computer\s+__run\s+([0-9a-fA-F-]+)", args)
        if m_raft_run:
            worker_id = m_raft_run.group(1)[:8]
            raft_workers.append(worker_id)

        for rule in AGENT_RULES:
            if any(re.search(ex, args) for ex in rule["exclude"]):
                continue
            if any(re.search(pat, args) for pat in rule["patterns"]):
                name = rule["name"]
                bucket = agent_buckets.setdefault(
                    name,
                    {
                        "name": name,
                        "status": "running",
                        "instances": 0,
                        "cpu_pct": 0.0,
                        "mem_mb": 0.0,
                        "uptime": etime_s,
                        "detail": "",
                    },
                )
                bucket["instances"] += 1
                bucket["cpu_pct"] += cpu
                bucket["mem_mb"] += rss_kb / 1024.0
                if cpu >= 2.0:
                    bucket["status"] = "active"
                break

    if raft_workers:
        if "Raft" in agent_buckets:
            agent_buckets["Raft"]["detail"] = f"{len(raft_workers)} worker(s)"
        for wid in raft_workers[:2]:
            auto_tasks.append(
                {
                    "id": f"auto-raft-{wid}",
                    "title": f"Raft Worker {wid}",
                    "agent": "Raft",
                    "status": "running",
                    "progress": None,
                    "detail": "Connected daemon worker",
                    "source": "auto",
                    "updated_at": int(time.time()),
                }
            )

    agents = []
    for item in agent_buckets.values():
        item["cpu_pct"] = round(item["cpu_pct"], 1)
        item["mem_mb"] = round(item["mem_mb"])
        agents.append(item)

    agents.sort(key=lambda a: (0 if a["status"] == "active" else 1, -a["cpu_pct"], a["name"]))

    cpu_info = {
        "cores": cores,
        "usage_percent": round(min(100.0, total_cpu / cores), 1),
        "load_1m": round(load_1m, 2),
        "load_5m": round(load_5m, 2),
        "load_15m": round(load_15m, 2),
    }
    return cpu_info, agents, auto_tasks


def collect_rex_info() -> dict[str, Any]:
    rex_bin = shutil.which("rex") or "/opt/homebrew/bin/rex"
    if not os.path.exists(rex_bin):
        return {"available": False, "sessions": [], "block_count": 0}

    sess_raw = run_cmd([rex_bin, "--autostart=false", "ls", "--json"], timeout=1.5)
    blocks_raw = run_cmd([rex_bin, "--autostart=false", "block", "list", "--json"], timeout=1.5)

    sessions: list[dict[str, str]] = []
    block_count = 0
    try:
        if sess_raw:
            parsed = json.loads(sess_raw)
            for s in parsed.get("sessions", []):
                sessions.append(
                    {
                        "id": str(s.get("session_id", "")),
                        "label": str(s.get("label", "session")),
                    }
                )
    except Exception:
        pass

    try:
        if blocks_raw:
            parsed = json.loads(blocks_raw)
            block_count = len(parsed.get("blocks", []))
    except Exception:
        pass

    return {
        "available": bool(sessions or block_count),
        "session_count": len(sessions),
        "block_count": block_count,
        "sessions": sessions[:5],
    }


class TaskStore:
    def __init__(self, path: Path) -> None:
        self._path = path
        self._lock = threading.Lock()
        self._tasks: dict[str, dict[str, Any]] = {}
        self._load()

    def _load(self) -> None:
        if not self._path.exists():
            return
        try:
            data = json.loads(self._path.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                self._tasks = data
        except Exception:
            self._tasks = {}

    def _save(self) -> None:
        try:
            self._path.parent.mkdir(parents=True, exist_ok=True)
            self._path.write_text(json.dumps(self._tasks, ensure_ascii=False, indent=2), encoding="utf-8")
        except Exception:
            pass

    def upsert(self, payload: dict[str, Any]) -> dict[str, Any]:
        task_id = str(payload.get("id") or f"task-{int(time.time() * 1000)}")
        status = str(payload.get("status") or "running").lower()
        if status not in STATUS_PRIORITY:
            status = "running"
        progress = payload.get("progress")
        if progress is not None:
            try:
                progress = max(0, min(100, int(progress)))
            except (TypeError, ValueError):
                progress = None

        entry = {
            "id": task_id,
            "title": str(payload.get("title") or "Untitled Task")[:80],
            "agent": str(payload.get("agent") or "AI")[:24],
            "status": status,
            "progress": progress,
            "detail": str(payload.get("detail") or "")[:120],
            "source": "push",
            "updated_at": int(time.time()),
        }
        with self._lock:
            self._tasks[task_id] = entry
            self._save()
        return entry

    def delete(self, task_id: str) -> bool:
        with self._lock:
            removed = self._tasks.pop(task_id, None) is not None
            if removed:
                self._save()
            return removed

    def clear(self) -> None:
        with self._lock:
            self._tasks.clear()
            self._save()

    def list_tasks(self) -> list[dict[str, Any]]:
        now = int(time.time())
        with self._lock:
            # Prune done tasks older than 2 hours
            stale = [
                tid
                for tid, t in self._tasks.items()
                if t.get("status") == "done" and now - int(t.get("updated_at", now)) > 7200
            ]
            for tid in stale:
                self._tasks.pop(tid, None)
            if stale:
                self._save()
            return list(self._tasks.values())


class TelemetryCollector:
    def __init__(self, task_store: TaskStore) -> None:
        self._task_store = task_store
        self._lock = threading.Lock()
        self._snapshot: dict[str, Any] = {}
        self._tailscale_ip = detect_tailscale_ip()
        self._hostname = socket.gethostname().removesuffix(".local")
        self.refresh()
        t = threading.Thread(target=self._loop, daemon=True)
        t.start()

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
        cpu, agents, auto_tasks = collect_processes_and_cpu()
        rex = collect_rex_info()

        if rex.get("available"):
            for a in agents:
                if a["name"] == "Rex":
                    a["detail"] = f"{rex['session_count']}S · {rex['block_count']}B"
                    if rex["block_count"] > 0:
                        a["status"] = "active"
            for s in rex.get("sessions", [])[:2]:
                auto_tasks.append(
                    {
                        "id": f"auto-rex-{s['id']}",
                        "title": f"Rex: {s['label']}",
                        "agent": "Rex",
                        "status": "running",
                        "progress": None,
                        "detail": f"{rex['block_count']} terminal block(s)",
                        "source": "auto",
                        "updated_at": int(time.time()),
                    }
                )

        pushed = self._task_store.list_tasks()
        all_tasks = pushed + auto_tasks
        all_tasks.sort(
            key=lambda t: (
                0 if t.get("source") == "push" else 1,
                STATUS_PRIORITY.get(t.get("status", "running"), 9),
                -int(t.get("updated_at", 0)),
            )
        )

        waiting_count = sum(1 for t in all_tasks if t.get("status") == "waiting")
        error_count = sum(1 for t in all_tasks if t.get("status") == "error")
        running_count = sum(1 for t in all_tasks if t.get("status") == "running")

        snap = {
            "version": 1,
            "timestamp": int(time.time()),
            "host": {
                "name": self._hostname,
                "tailscale_ip": self._tailscale_ip,
                "uptime_sec": collect_uptime_sec(),
            },
            "memory": memory,
            "cpu": cpu,
            "rex": rex,
            "ai_agents": agents,
            "tasks": all_tasks[:12],
            "summary": {
                "agents_total": len(agents),
                "agents_active": sum(1 for a in agents if a["status"] == "active"),
                "tasks_running": running_count,
                "tasks_waiting": waiting_count,
                "tasks_error": error_count,
            },
        }
        with self._lock:
            self._snapshot = snap
        return snap

    def get_snapshot(self) -> dict[str, Any]:
        with self._lock:
            return dict(self._snapshot)


def make_handler(collector: TelemetryCollector, task_store: TaskStore, token: str):
    class FlipPulseHandler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: Any) -> None:
            return

        def _check_auth(self) -> bool:
            if not token:
                return True
            auth = self.headers.get("Authorization", "")
            return auth == f"Bearer {token}"

        def _send_json(self, code: int, payload: Any) -> None:
            raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(raw)

        def do_GET(self) -> None:
            path = urlparse(self.path).path
            if path == "/healthz":
                self._send_json(200, {"ok": True, "ts": int(time.time())})
                return
            if not self._check_auth():
                self._send_json(401, {"error": "unauthorized"})
                return
            if path == "/api/status":
                self._send_json(200, collector.get_snapshot())
                return
            if path == "/api/tasks":
                self._send_json(200, {"tasks": task_store.list_tasks()})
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
                length = int(self.headers.get("Content-Length", "0") or "0")
                if length > 65536:
                    self._send_json(413, {"error": "payload_too_large"})
                    return
                body = self.rfile.read(length) if length > 0 else b"{}"
                try:
                    data = json.loads(body.decode("utf-8"))
                    if not isinstance(data, dict):
                        raise ValueError("JSON object expected")
                except Exception as exc:
                    self._send_json(400, {"error": f"invalid_json: {exc}"})
                    return
                entry = task_store.upsert(data)
                collector.refresh()
                self._send_json(200, {"ok": True, "task": entry})
                return
            self._send_json(404, {"error": "not_found"})

        def do_DELETE(self) -> None:
            if not self._check_auth():
                self._send_json(401, {"error": "unauthorized"})
                return
            path = urlparse(self.path).path
            if path.startswith("/api/tasks/"):
                task_id = path[len("/api/tasks/"):]
                ok = task_store.delete(task_id)
                collector.refresh()
                self._send_json(200 if ok else 404, {"ok": ok})
                return
            self._send_json(404, {"error": "not_found"})

    return FlipPulseHandler


def main() -> None:
    parser = argparse.ArgumentParser(description="FlipPulse macOS Telemetry & AI Agent Daemon")
    parser.add_argument("--bind", default=os.environ.get("FLIP_PULSE_BIND", "0.0.0.0"),
                        help="Bind address (use 'tailscale' to bind only to Tailscale IPv4, default 0.0.0.0)")
    parser.add_argument("--port", type=int, default=int(os.environ.get("FLIP_PULSE_PORT", str(DEFAULT_PORT))),
                        help=f"Listen port (default {DEFAULT_PORT})")
    parser.add_argument("--token", default=os.environ.get("FLIP_PULSE_TOKEN", ""),
                        help="Optional Bearer token for API authentication")
    args = parser.parse_args()

    bind_addr = args.bind
    if bind_addr == "tailscale":
        bind_addr = detect_tailscale_ip() or "127.0.0.1"

    task_store = TaskStore(TASKS_FILE)
    collector = TelemetryCollector(task_store)
    server = ThreadingHTTPServer((bind_addr, args.port), make_handler(collector, task_store, args.token))
    ts_ip = detect_tailscale_ip()
    print(f"FlipPulse agent listening on http://{bind_addr}:{args.port} (tailscale: {ts_ip or 'n/a'})", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
