#!/usr/bin/env python3
"""
Push a custom AI task or remaining quota update to the FlipPulse Mac daemon.

Examples:
  ./flippulse_push.py task --id build-1 --agent Claude --status running --progress 40 --title "Running tests"
  ./flippulse_push.py quota --id claude --remaining 82 --sub "5h · Pro" --reset "2h15m"
  ./flippulse_push.py quota --id antigravity --remaining 91 --sub "Neon"
"""

from __future__ import annotations

import argparse
import json
import os
import urllib.request


def post_json(url: str, token: str, payload: dict) -> None:
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers={
            "Content-Type": "application/json",
            **({"Authorization": f"Bearer {token}"} if token else {}),
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=5) as resp:
        print(resp.read().decode("utf-8"))


def main() -> None:
    parser = argparse.ArgumentParser(description="Push task or quota updates to FlipPulse daemon")
    parser.add_argument("--url", default=os.environ.get("FLIP_PULSE_URL", "http://127.0.0.1:9847"))
    parser.add_argument("--token", default=os.environ.get("FLIP_PULSE_TOKEN", ""))
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_task = sub.add_parser("task")
    p_task.add_argument("--id", required=True)
    p_task.add_argument("--title", required=True)
    p_task.add_argument("--agent", default="Claude")
    p_task.add_argument("--status", choices=["running", "waiting", "done", "error"], default="running")
    p_task.add_argument("--progress", type=int, default=None)
    p_task.add_argument("--detail", default="")

    p_quota = sub.add_parser("quota")
    p_quota.add_argument("--id", choices=["antigravity", "codex", "claude"], required=True)
    p_quota.add_argument("--remaining", type=float, default=None)
    p_quota.add_argument("--weekly", type=float, default=None, help="Weekly remaining percent (0-100)")
    p_quota.add_argument("--monthly", type=float, default=None, help="Monthly remaining percent (0-100)")
    p_quota.add_argument("--weekly-label", default="")
    p_quota.add_argument("--monthly-label", default="")
    p_quota.add_argument("--sub", default="")
    p_quota.add_argument("--reset", default="")

    args = parser.parse_args()
    base = args.url.rstrip("/")

    if args.cmd == "task":
        post_json(
            f"{base}/api/tasks",
            args.token,
            {
                "id": args.id,
                "title": args.title,
                "agent": args.agent,
                "status": args.status,
                "progress": args.progress,
                "detail": args.detail,
            },
        )
    else:
        post_json(
            f"{base}/api/quotas",
            args.token,
            {
                "id": args.id,
                "remaining_percent": args.remaining if args.remaining is not None else args.weekly,
                "weekly_remaining_percent": args.weekly,
                "weekly_label": args.weekly_label,
                "monthly_remaining_percent": args.monthly,
                "monthly_label": args.monthly_label,
                "sub_label": args.sub,
                "reset_label": args.reset,
            },
        )


if __name__ == "__main__":
    main()
