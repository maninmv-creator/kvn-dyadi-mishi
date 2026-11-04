#!/usr/bin/env bash
# Собирает ядро (libv2ray.aar) и скачивает базы geoip и geosite.
# Нужны: Go, Android SDK и NDK (ANDROID_HOME, ANDROID_NDK_HOME), git, curl.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

git clone https://github.com/2dust/AndroidLibXrayLite.git "$WORK/lib"
cd "$WORK/lib"
# По умолчанию берём последний выпуск, а не разрабатываемую ветку.
REF="${XRAY_LIB_REF:-$(git tag --sort=-creatordate | head -n 1)}"
git checkout "${REF:-main}"
export PATH="$PATH:$(go env GOPATH)/bin"
go install golang.org/x/mobile/cmd/gomobile@latest
go install golang.org/x/mobile/cmd/gobind@latest
gomobile init
go mod tidy -v
gomobile bind -v -target=android/arm64,android/arm,android/amd64 -androidapi 26 -trimpath \
  -ldflags='-s -w -buildid= -checklinkname=0' -o libv2ray.aar ./
mkdir -p "$ROOT/android/app/libs"
cp libv2ray.aar "$ROOT/android/app/libs/libv2ray.aar"
go list -m -f '{{.Version}}' github.com/xtls/xray-core > "$ROOT/android/app/libs/core-version.txt"

ASSETS="$ROOT/android/app/src/main/assets"
mkdir -p "$ASSETS"
for name in geoip.dat geosite.dat; do
  curl -fsSL --retry 3 -o "$ASSETS/$name" "https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/$name"
done
echo "Готово: libv2ray.aar и базы маршрутизации"
