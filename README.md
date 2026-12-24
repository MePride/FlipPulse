# FlipPulse

Always-glanceable **Samsung Galaxy Z Flip 6 Cover Screen (Flex Window)** telemetry & AI quota monitor over **Tailscale** — viewable **without unlocking your phone**.

<p align="center">
  <img src="docs/cover-preview.png" width="360" alt="FlipPulse Cover Screen Preview with Galaxy Z Flip 6 Camera Cutout Mask" />
</p>

## Highlights (v0.2.0)

- **Concentric Activity Rings**: High-DPI AMOLED canvas (`720×748`) showing Mac **RAM** (outer), **CPU** (middle), and **Disk** (inner) utilization with subtle bloom and tabular readouts.
- **Focused AI Remaining Quotas**: Strictly tracks **Antigravity**, **Codex**, and **Claude** with bespoke Canvas vector brand marks:
  - **Codex**: Automatically parses live remaining window `%`, reset countdown, and credit balance from `~/.codex/sessions/*/*/*/*.jsonl`.
  - **Antigravity / Claude**: Tracks live active sessions automatically and supports `POST /api/quotas` for pushing exact remaining `%`.
- **Icon-Tagged Live Sessions**: Displays active Antigravity, Codex, Claude, and Rex terminal sessions with matching brand marks, live status dots, and step/block metrics.
- **Galaxy Z Flip 6 Camera Cutout Avoidance**: Hard-clipped safe layout guarantees zero pixels in the bottom-right dual-camera zone (`[320,720) × [628,748)`), with an unlock-free `● HH:mm · ↻` sync pill aligned cleanly in the bottom-left folder tab.
- **Unlock-Free Swipe + Android 16 Now Bar**: Registered as a native Samsung `sub_screen` widget + Android 16 Promoted Live Update notification for One UI 8.5 Now Bar.

## 1. Mac Telemetry Daemon (`agent/`)

Zero external dependencies (Python 3 stdlib only).

```bash
# Run manually
python3 agent/flippulse_agent.py --bind 0.0.0.0 --port 9847

# Or install as auto-starting macOS LaunchAgent
./agent/install_launchd.sh
```

### Push Custom Tasks or AI Quotas
```bash
# Push a custom AI task
python3 agent/flippulse_push.py task \
  --id "pr-42" --agent Claude --status running --progress 65 --title "Running tests"

# Push Antigravity or Claude remaining quota %
python3 agent/flippulse_push.py quota --id claude --remaining 82 --sub "5h · Max"
python3 agent/flippulse_push.py quota --id antigravity --remaining 90 --sub "Neon"
```

## 2. Android Cover Screen App (`android/`)

### Build APK
```bash
cd android
./gradlew assembleDebug
```

### Setup on Galaxy Z Flip 6
1. Install **`FlipPulse-v0.2.0.apk`** from [Releases](https://github.com/MePride/FlipPulse/releases) (or track updates automatically in **Obtainium**).
2. Open **FlipPulse**, enter your Mac's Tailscale URL (e.g. `http://100.x.x.x:9847`), enable **外屏 15s 自动轮询 & Now Bar 胶囊**, and tap **保存配置并立即同步**.
3. Go to **Settings → Cover screen → Widgets** and enable **FlipPulse AI & Mac**. Fold the phone and swipe left without unlocking; tap `↻` anytime to refresh.
