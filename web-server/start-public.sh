#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PORT="${PORT:-3000}"

echo "🌾 正在啟動農地排程導航本機伺服器（Port ${PORT}）..."
PORT="${PORT}" node "${SCRIPT_DIR}/server.mjs" &
SERVER_PID=$!

cleanup() {
  echo ""
  echo "正在關閉本機伺服器與外網通道..."
  kill "${SERVER_PID}" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

sleep 1
echo "🌐 正在開啟 Cloudflare 外網 HTTPS 通道..."
cloudflared tunnel --url "http://localhost:${PORT}"
