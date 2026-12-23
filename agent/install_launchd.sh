#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
AGENT_SCRIPT="${SCRIPT_DIR}/flippulse_agent.py"
PLIST_PATH="${HOME}/Library/LaunchAgents/com.mepride.flippulse.agent.plist"
LOG_DIR="${HOME}/Library/Logs/FlipPulse"
PYTHON_BIN="$(command -v python3)"
PORT="${FLIP_PULSE_PORT:-9847}"
BIND="${FLIP_PULSE_BIND:-0.0.0.0}"
TOKEN="${FLIP_PULSE_TOKEN:-}"

mkdir -p "${HOME}/Library/LaunchAgents" "${LOG_DIR}"
chmod +x "${AGENT_SCRIPT}" "${SCRIPT_DIR}/flippulse_push.py"

cat > "${PLIST_PATH}" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key>
  <string>com.mepride.flippulse.agent</string>
  <key>ProgramArguments</key>
  <array>
    <string>${PYTHON_BIN}</string>
    <string>${AGENT_SCRIPT}</string>
    <string>--bind</string>
    <string>${BIND}</string>
    <string>--port</string>
    <string>${PORT}</string>
  </array>
  <key>EnvironmentVariables</key>
  <dict>
    <key>PATH</key>
    <string>/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin</string>
    <key>FLIP_PULSE_TOKEN</key>
    <string>${TOKEN}</string>
  </dict>
  <key>RunAtLoad</key>
  <true/>
  <key>KeepAlive</key>
  <true/>
  <key>StandardOutPath</key>
  <string>${LOG_DIR}/agent.stdout.log</string>
  <key>StandardErrorPath</key>
  <string>${LOG_DIR}/agent.stderr.log</string>
</dict>
</plist>
EOF

launchctl bootout "gui/$(id -u)" "${PLIST_PATH}" 2>/dev/null || true
launchctl bootstrap "gui/$(id -u)" "${PLIST_PATH}"
echo "Installed and started LaunchAgent: ${PLIST_PATH}"
echo "Logs: ${LOG_DIR}/agent.stdout.log"
