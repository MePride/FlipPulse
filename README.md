# FlipPulse

Always-glanceable **Samsung Galaxy Z Flip 6 Cover Screen (Flex Window)** telemetry & AI quota monitor over **Tailscale** — with **two selectable hardware-grade themes**, **60fps silky animations**, **auto-show on cover wake**, and **Tent Mode always-on display**.

<p align="center">
  <img src="docs/live-theme-2.png" width="340" alt="FlipPulse Theme B — Apple Glass (Real Z Flip 6 Capture)" />
  &nbsp;&nbsp;
  <img src="docs/live-theme-1.png" width="340" alt="FlipPulse Theme C — Nothing Dot-Matrix (Real Z Flip 6 Capture)" />
</p>

## Highlights (v0.3.1)

- **Hardware-Grade OLED Burn-In Guard (Zero-Jump)**:
  - **Imperceptible 3:2 Lissajous Sub-Pixel Weave**: continuously glides within `±5px × ±4.5px` over a 10-minute cycle (`~0.10 px/s`) with `0.985×` safe inset — zero visible jumping, zero edge clipping, and always clear of the dual-camera cutout.
  - **90s Idle Ambient Luminance Guard**: smoothly dims bright peaks to `~68%` (cutting OLED wear by >55% while true `#000000` black stays off); instant `240ms` wake back to `100%` on any tap.
  - **15-Min Silent Pixel Rest & Thermal Throttle**: periodic `2.2s` soft fade-to-black rest cycle and `4fps` idle thermal throttling (60fps during real transitions).
- **Two Switchable Cover Themes** (tap `B · GLASS` / `C · DOT` directly on the cover screen):
  - **Theme B · Apple Glass**: Deep obsidian frosted Bento cards with specular top-rim sheen, luminous concentric rounded-square gauges, centered AI brand icons.
  - **Theme C · Nothing Dot**: Concentric LED dot-matrix rounded-square progress rings, vector 5×7 dot-matrix numerals, Swiss hairline grid, single signal-red accent.
- **Smooth 60fps Motion (`CoverFaceView`)**:
  - 650ms ease-in-out progress ring interpolation (no snapping or jerky jumping)
  - Calm 2.8s breathing pulse on live status dots
  - 260ms cross-fade theme transition & 360° refresh spin
- **Focused AI Remaining Quotas**: Strictly tracks **Antigravity**, **Codex** (auto-parses live `%` & credit balance from `~/.codex/sessions/*/*/*/*.jsonl`), and **Claude** with bespoke vector icons.
- **Tent Mode Always-On & Auto-Wake**:
  - Automatically detects Z Flip 6 Flex Window and holds `SCREEN_BRIGHT_WAKE_LOCK` (`FLAG_KEEP_SCREEN_ON`) so it never times out in Tent Mode.
  - `PulseMonitorService` listens for `ACTION_SCREEN_ON` and automatically brings FlipPulse back on top of Display 1 whenever you wake the folded/tent cover screen (leaving the inner screen untouched).
- **Galaxy Z Flip 6 Camera Cutout Safe**: All elements & touch pills sit strictly outside the bottom-right dual-camera cutout (`Rect(379, 654, 748, 720)`).

## 1. Mac Telemetry Daemon (`agent/`)

Zero external dependencies (Python 3 stdlib only).

```bash
# Install and start as auto-restarting macOS LaunchAgent
./agent/install_launchd.sh

# Push custom AI task or quota override
python3 agent/flippulse_push.py task --id pr-42 --agent Claude --status running --progress 65 --title "Running tests"
python3 agent/flippulse_push.py quota --id claude --remaining 82 --sub "5h · Max"
```

## 2. Android App (`android/`)

```bash
cd android
./gradlew assembleDebug
```

Download prebuilt APKs from [Releases](https://github.com/MePride/FlipPulse/releases) or track updates automatically in **Obtainium**.
