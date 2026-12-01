#!/usr/bin/env bash
set -euo pipefail

UID_NUM="$(id -u)"
LAUNCH_AGENTS_DIR="${HOME}/Library/LaunchAgents"

launchctl bootout "gui/${UID_NUM}/com.farmnav.tunnel" 2>/dev/null || true
launchctl bootout "gui/${UID_NUM}/com.farmnav.webserver" 2>/dev/null || true

rm -f "${LAUNCH_AGENTS_DIR}/com.farmnav.tunnel.plist"
rm -f "${LAUNCH_AGENTS_DIR}/com.farmnav.webserver.plist"

echo "✅ 已停止並移除「農地排程導航」開機自動啟動服務。"
