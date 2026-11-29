#!/usr/bin/env bash
# 一键起服务：默认 HTTP 8080；要 HTTPS 执行 HTTPS=1 ./start.sh（需 certs/）
set -e
cd "$(dirname "$0")"
export PORT="${PORT:-8080}"
export ADMIN_KEY="${ADMIN_KEY:-fj-8f3a2c9d}"
if [ "$HTTPS" = "1" ]; then
  echo "[*] HTTPS 模式 :$PORT"
else
  echo "[*] HTTP  模式 :$PORT"
fi
exec node server.js
