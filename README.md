# FlipPulse

Always-glanceable **Samsung Galaxy Z Flip Cover Screen (Flex Window)** telemetry & AI agent monitor over **Tailscale**.

View your Mac's real-time memory, memory pressure, CPU load, running AI agents (Rex, Claude Code, Codex, Raft, Antigravity, Devin, Ollama, Cursor, etc.), and live AI task execution status directly on your Z Flip cover screen — **without unlocking your phone**.

## Architecture

```text
Mac (Tailscale IP:9847)                        Galaxy Z Flip 6 (One UI 8.5 / Android 16)
┌──────────────────────────────────┐           ┌────────────────────────────────────────┐
│ agent/flippulse_agent.py         │  Tailscale│ CoverPulseWidgetProvider (sub_screen)  │
│  • macOS RAM / Pressure / Swap   │ ────────► │  • Swipe left on locked cover screen   │
│  • CPU & Loadavg                 │   HTTP    │  • Unlock-free ↻ broadcast refresh     │
│  • Rex sessions & blocks         │  /api/    ├────────────────────────────────────────┤
│  • AI agent process detection    │  status   │ PulseMonitorService (Android 16 API 36)│
│  • POST /api/tasks push API      │           │  • Promoted Live Update → Now Bar pill │
└──────────────────────────────────┘           └────────────────────────────────────────┘
```

## 1. Mac Telemetry Daemon (`agent/`)

Zero external Python dependencies (Python 3 stdlib only).

### Run manually
```bash
python3 agent/flippulse_agent.py --bind 0.0.0.0 --port 9847
```

Optional authentication token:
```bash
FLIP_PULSE_TOKEN="your-secret" python3 agent/flippulse_agent.py --bind tailscale --port 9847
```

### Install as macOS background LaunchAgent
```bash
./agent/install_launchd.sh
```

### Push custom AI / Hook task updates
Any AI coding agent (Claude Code hooks, Codex, CI scripts, cron) can push live tasks to your cover screen:
```bash
python3 agent/flippulse_push.py \
  --id "pr-42" \
  --agent "Claude" \
  --status running \
  --progress 65 \
  --title "Running test suite" \
  --detail "12/18 passed"
```
Supported statuses: `running`, `waiting` (highlighted amber at top), `error` (red), `done` (green, auto-pruned after 2h).

## 2. Android Cover Screen App (`android/`)

### Build APK
```bash
cd android
./gradlew assembleDebug
```
Output APK: `android/app/build/outputs/apk/debug/app-debug.apk`

### Setup on Galaxy Z Flip 6
1. Install the APK and open **FlipPulse**.
2. Enter your Mac's Tailscale URL (e.g. `http://100.x.x.x:9847`) and optional Bearer Token, then tap **保存配置并立即同步**.
3. Toggle **外屏实时轮询 & Now Bar 胶囊** ON to enable background polling (15s) and Samsung Now Bar Live Updates.
4. Add the native cover widget for **unlock-free swiping**:
   - **Settings → Cover screen → Widgets → FlipPulse AI & Mac**
   - Fold the phone, wake the cover screen, and swipe left — tap `↻` anytime to refresh without unlocking.
5. Optionally add **FlipPulse** to **Good Lock → MultiStar → Launcher Widget** for the full-screen interactive cover dashboard.

## API Reference

| Endpoint | Method | Description |
| --- | --- | --- |
| `/healthz` | `GET` | Health check |
| `/api/status` | `GET` | Full telemetry JSON (host, memory, CPU, Rex, AI agents, tasks) |
| `/api/tasks` | `GET` | List pushed tasks |
| `/api/tasks` | `POST` | Upsert a task (`id`, `title`, `agent`, `status`, `progress`, `detail`) |
| `/api/tasks/{id}` | `DELETE` | Remove a pushed task |
| `/api/tasks/clear` | `POST` | Clear all pushed tasks |
