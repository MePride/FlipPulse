#!/usr/bin/env python3
"""
Push a custom AI / script task update to the local FlipPulse Mac daemon.

Example:
  ./flippulse_push.py --id build-1 --agent Claude --status running --progress 40 --title "Running tests"
  ./flippulse_push.py --id build-1 --agent Claude --status waiting --title "Approve PR #42"
  ./flippulse_push.py --id build-1 --agent Claude --status done --progress 100 --title "Tests passed"
"""

from __future__ import annotations

import argparse
import json
import os
import urllib.request


def main() -> None:
    parser = argparse.ArgumentParser(description="Push a task status event to FlipPulse daemon")
    parser.add_argument("--url", default=os.environ.get("FLIP_PULSE_URL", "http://127.0.0.1:9847"))
    parser.add_argument("--token", default=os.environ.get("FLIP_PULSE_TOKEN", ""))
    parser.add_argument("--id", required=True)
    parser.add_argument("--title", required=True)
    parser.add_argument("--agent", default="Claude")
    parser.add_argument("--status", choices=["running", "waiting", "done", "error"], default="running")
    parser.add_argument("--progress", type=int, default=None)
    parser.add_argument("--detail", default="")
    args = parser.parse_args()

    payload = {
        "id": args.id,
        "title": args.title,
        "agent": args.agent,
        "status": args.status,
        "progress": args.progress,
        "detail": args.detail,
    }
    req = urllib.request.Request(
        f"{args.url.rstrip('/')}/api/tasks",
        data=json.dumps(payload).encode("utf-8"),
        headers={
            "Content-Type": "application/json",
            **({"Authorization": f"Bearer {args.token}"} if args.token else {}),
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=5) as resp:
        print(resp.read().decode("utf-8"))


if __name__ == "__main__":
    main()
