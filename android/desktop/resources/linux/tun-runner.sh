#!/usr/bin/env bash
# Запускает Xray с правами администратора (pkexec на Linux, osascript на macOS) и следит за ним.
# Ядро останавливается, когда приложение просит об этом или само закрывается.
set -u
CONFIG_PATH="${1:?config path required}"
STATE_DIR="${2:?state dir required}"
PARENT_PID="${3:?parent pid required}"
ASSET_DIR="${4:?asset dir required}"

STOP_FILE="$STATE_DIR/tun.stop"
STATUS_FILE="$STATE_DIR/tun.status"
LOG="$STATE_DIR/xray.log"
XRAY="$ASSET_DIR/xray"

rm -f "$STOP_FILE"
export XRAY_LOCATION_ASSET="$ASSET_DIR"
chmod +x "$XRAY" 2>/dev/null || true

if [ ! -x "$XRAY" ]; then
  echo "xray binary is missing or not executable: $XRAY" > "$LOG.err"
  echo failed > "$STATUS_FILE"
  exit 1
fi

"$XRAY" run -c "$CONFIG_PATH" > "$LOG" 2> "$LOG.err" &
CORE=$!

sleep 2
if ! kill -0 "$CORE" 2>/dev/null; then
  echo failed > "$STATUS_FILE"
  exit 1
fi
echo running > "$STATUS_FILE"

while kill -0 "$CORE" 2>/dev/null; do
  if [ -f "$STOP_FILE" ] || ! kill -0 "$PARENT_PID" 2>/dev/null; then
    kill "$CORE" 2>/dev/null
    sleep 0.3
    kill -9 "$CORE" 2>/dev/null
    break
  fi
  sleep 0.5
done

echo stopped > "$STATUS_FILE"
rm -f "$STOP_FILE"
