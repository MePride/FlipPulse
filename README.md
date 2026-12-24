# FlipPulse

Always-glanceable **Samsung Galaxy Z Flip 6 Cover Screen (Flex Window)** telemetry & AI quota monitor over **Tailscale** — with **two selectable hardware-grade themes**, **60fps silky animations**, **auto-show on cover wake**, and **Tent Mode always-on display**.

<p align="center">
  <img src="docs/live-multi-host.png" width="320" alt="FlipPulse v0.5.0 — Multi-Device Fleet Top Bar (Nothing Dot)" />
  &nbsp;&nbsp;
  <img src="docs/live-theme-crt.png" width="320" alt="FlipPulse Theme F — Retro CRT Terminal" />
</p>
<p align="center">
  <img src="docs/live-theme-eink.png" width="320" alt="FlipPulse Theme G — 1-Bit E-Ink Pixel Paper" />
  &nbsp;&nbsp;
  <img src="docs/live-theme-2.png" width="320" alt="FlipPulse Theme B — Apple Glass" />
</p>

## Highlights (v0.5.0)

- **Multi-Device Fleet Monitoring (Scheme H Top Switcher Bar)**:
  - Add multiple computers over **Tailscale** (macOS, Linux, or Windows — all running the same zero-dependency `agent/flippulse_agent.py`).
  - When 2+ computers are configured, a compact **Top Fleet Bar** automatically appears across all 4 themes: the focused machine highlights with its live RAM & AI summary, while other computers show compact segmented load bars (`R% C%`) and active AI count (`2 AI` / `IDLE` / `OFF`).
  - **1-tap any top-bar computer** (or swipe left/right) to switch focus immediately with silky 60fps ring transitions; single-computer setups keep the full-height single-host layout automatically.
- **Four Selectable Cover Themes + Auto-Hiding Controls** (default: **Nothing Dot**):
  - **Theme C · Nothing Dot**: Concentric LED dot-matrix rounded-square progress rings, vector 5×7 dot-matrix numerals, Swiss hairline grid, single signal-red accent.
  - **Theme F · Retro CRT Terminal**: Pure OLED pitch-black + subtle scanlines + phosphor-green VFD segmented rounded-square gauges + crisp pixel-art AI icons.
  - **Theme G · 1-Bit E-Ink Pixel**: Warm matte e-paper ivory + solid black / red / 1-bit Bayer halftone dithered gauges + pixel-art Mac Studio cube + sleek rounded camera notch.
  - **Theme B · Apple Glass**: Deep obsidian frosted Bento cards with specular top-rim sheen, luminous concentric rounded-square gauges, centered AI brand icons.
  - **Clean Auto-Hiding Switch Button**: The theme pill next to the sync clock stays hidden at rest; tap anywhere on the cover screen to smoothly reveal it for 5.5s and cycle through all 4 themes.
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

## 1. Cross-Platform Telemetry Daemon (`agent/`)

Zero external dependencies (Python 3 stdlib only — supports **macOS**, **Linux**, and **Windows**).

```bash
# macOS: install and start as auto-restarting LaunchAgent
./agent/install_launchd.sh

# Linux / Windows / any secondary computer on Tailscale:
python3 agent/flippulse_agent.py --host 0.0.0.0 --port 9847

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

## 3. iPhone Duo / iOS App & StandBy Widgets (`ios/`)

Native **SwiftUI** app tailored for the **iPhone Duo** 5.4-inch OLED outer screen (`678×466 pt` landscape Tent Mode) + **iOS 27 StandBy** dual widgets:

- **Widescreen Dual-Column Tent Mode (Layout 1)**: 4-computer Scheme H top fleet bar, giant 3-layer concentric rounded-square gauges, dot-matrix `RAM/CPU/DISK` (red CPU highlight), 3-column AI Quotas, 4-row `SESSIONS`, auto-hiding Theme/Settings pills, all 4 themes (`C · DOT`, `F · CRT`, `G · E-INK`, `B · GLASS`), `isIdleTimerDisabled` keep-awake, and 4-layer OLED Burn-In Guard.
- **StandBy Dual Widgets (`FlipPulseWidgets`)**: Unlocked-free Tent Mode StandBy widgets (Primary Triple Gauge + Multi-Host Fleet & Sessions with interactive `AppIntent` refresh).

```bash
open ios/FlipPulse.xcodeproj
# Or regenerate the project from ios/project.yml:
cd ios && xcodegen generate
```
