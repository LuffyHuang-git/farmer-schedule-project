#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
LAUNCH_AGENTS_DIR="${HOME}/Library/LaunchAgents"
LOGS_DIR="${HOME}/Library/Logs"
NODE_BIN="$(command -v node || echo /opt/homebrew/bin/node)"
CLOUDFLARED_BIN="$(command -v cloudflared || echo /opt/homebrew/bin/cloudflared)"

WEB_PLIST="${LAUNCH_AGENTS_DIR}/com.farmnav.webserver.plist"
TUNNEL_PLIST="${LAUNCH_AGENTS_DIR}/com.farmnav.tunnel.plist"

mkdir -p "${LAUNCH_AGENTS_DIR}" "${LOGS_DIR}"

# 寫入本機伺服器 LaunchAgent
cat > "${WEB_PLIST}" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key>
  <string>com.farmnav.webserver</string>
  <key>ProgramArguments</key>
  <array>
    <string>${NODE_BIN}</string>
    <string>${SCRIPT_DIR}/server.mjs</string>
  </array>
  <key>WorkingDirectory</key>
  <string>${SCRIPT_DIR}</string>
  <key>EnvironmentVariables</key>
  <dict>
    <key>PATH</key>
    <string>/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin</string>
    <key>PORT</key>
    <string>3000</string>
  </dict>
  <key>RunAtLoad</key>
  <true/>
  <key>KeepAlive</key>
  <true/>
  <key>StandardOutPath</key>
  <string>${LOGS_DIR}/farmnav-webserver.log</string>
  <key>StandardErrorPath</key>
  <string>${LOGS_DIR}/farmnav-webserver.log</string>
</dict>
</plist>
EOF

# 寫入 Cloudflare Tunnel LaunchAgent
cat > "${TUNNEL_PLIST}" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key>
  <string>com.farmnav.tunnel</string>
  <key>ProgramArguments</key>
  <array>
    <string>${CLOUDFLARED_BIN}</string>
    <string>tunnel</string>
    <string>--url</string>
    <string>http://localhost:3000</string>
  </array>
  <key>EnvironmentVariables</key>
  <dict>
    <key>PATH</key>
    <string>/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin</string>
  </dict>
  <key>RunAtLoad</key>
  <true/>
  <key>KeepAlive</key>
  <true/>
  <key>StandardOutPath</key>
  <string>${LOGS_DIR}/farmnav-tunnel.log</string>
  <key>StandardErrorPath</key>
  <string>${LOGS_DIR}/farmnav-tunnel.log</string>
</dict>
</plist>
EOF

# 清空舊 tunnel log，避免讀到過期網址
: > "${LOGS_DIR}/farmnav-tunnel.log"

UID_NUM="$(id -u)"
launchctl bootout "gui/${UID_NUM}/com.farmnav.webserver" 2>/dev/null || true
launchctl bootout "gui/${UID_NUM}/com.farmnav.tunnel" 2>/dev/null || true

launchctl bootstrap "gui/${UID_NUM}" "${WEB_PLIST}"
launchctl bootstrap "gui/${UID_NUM}" "${TUNNEL_PLIST}"

echo "✅ 已註冊 macOS 開機自動啟動服務："
echo "   - ${WEB_PLIST}"
echo "   - ${TUNNEL_PLIST}"
echo "⏳ 等待取得最新 Cloudflare 外網網址..."

for i in $(seq 1 15); do
  URL="$(grep -Eo 'https://[a-z0-9-]+\.trycloudflare\.com' "${LOGS_DIR}/farmnav-tunnel.log" | tail -n 1 || true)"
  if [ -n "${URL}" ]; then
    echo "🌐 目前外網 HTTPS 網址：${URL}"
    echo "💻 本機電腦網址：       http://localhost:3000"
    exit 0
  fi
  sleep 1
done

echo "⚠️ 服務已啟動，但尚未在 15 秒內取得外網網址，請稍後執行 ./web-server/show-public-url.sh 查看。"
