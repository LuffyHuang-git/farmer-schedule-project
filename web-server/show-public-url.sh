#!/usr/bin/env bash
set -euo pipefail

LOG="${HOME}/Library/Logs/farmnav-tunnel.log"
URL="$(grep -Eo 'https://[a-z0-9-]+\.trycloudflare\.com' "${LOG}" 2>/dev/null | tail -n 1 || true)"

echo "=== 農地排程導航 服務狀態 ==="
launchctl list | grep -E "com\.farmnav\.(webserver|tunnel)" || echo "（目前未偵測到背景服務）"
echo ""
if [ -n "${URL}" ]; then
  echo "🌐 目前外網 HTTPS 網址：${URL}"
else
  echo "⚠️ 尚未找到外網網址（請確認 ${LOG}）"
fi
echo "💻 本機電腦網址：       http://localhost:3000"
