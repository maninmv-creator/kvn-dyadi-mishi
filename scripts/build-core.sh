#!/usr/bin/env bash
# Собирает ядро (libv2ray.aar) и скачивает базы geoip и geosite.
# Нужны: Go, Android SDK и NDK (ANDROID_HOME, ANDROID_NDK_HOME), git, curl, jq.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

git clone https://github.com/2dust/AndroidLibXrayLite.git "$WORK/lib"
cd "$WORK/lib"
# Keep the audited v26.12.31 revision stable across application releases.
REF="${XRAY_LIB_REF:-3cb2f5d29ed0d70e55749a41c2e5b4eedf4e8a75}"
git checkout "$REF"
# Repair the affected versions bundled by AndroidLibXrayLite when upstream still pins them.
# Exact matching avoids downgrading dependencies in newer upstream releases.
CORE_VERSION_BEFORE=$(go list -m -f '{{.Version}}' github.com/xtls/xray-core)
while read -r module affected fixed; do
  current=$(go list -m -f '{{.Version}}' "$module" 2>/dev/null || true)
  if [ -n "$current" ] && [ "$current" = "$affected" ]; then go get "$module@$fixed"; fi
done <<'SECURITY_PATCHES'
github.com/gorilla/websocket v1.5.3 v1.5.4-0.20240701034025-d67f41855da4
github.com/andybalholm/brotli v1.2.3 v1.2.7
github.com/klauspost/compress v1.20.0 v1.20.2
github.com/klauspost/compress v1.20.1 v1.20.2
golang.org/x/net v0.61.0 v0.64.0
golang.org/x/net v0.62.0 v0.64.0
golang.org/x/net v0.63.0 v0.64.0
golang.org/x/crypto v0.58.0 v0.58.1-0.20261009181718-2f1f834330b2
github.com/pion/dtls/v3 v3.1.5 v3.1.14
SECURITY_PATCHES
go mod tidy
[ "$(go list -m -f '{{.Version}}' github.com/xtls/xray-core)" = "$CORE_VERSION_BEFORE" ] || {
  echo "Security patch unexpectedly changed Xray core" >&2; exit 1;
}

XRAY_SOURCE=$(go list -m -f '{{.Dir}}' github.com/xtls/xray-core)
cp -R "$XRAY_SOURCE" "$WORK/xray"
chmod -R u+w "$WORK/xray"
python3 "$ROOT/scripts/patch-active-host.py" "$WORK/xray"
gofmt -w "$WORK/xray/app/dispatcher/default.go"
go mod edit -replace="github.com/xtls/xray-core=$WORK/xray"
cp "$ROOT/scripts/active_host.go" ./active_host.go
cp "$ROOT/scripts/kvn_wire.go" ./kvn_wire.go
gofmt -w kvn_wire.go
go mod edit -require=github.com/amnezia-vpn/amneziawg-go/v3@v3.1.20261221
go mod download github.com/amnezia-vpn/amneziawg-go/v3
grep -Fxq 'github.com/amnezia-vpn/amneziawg-go/v3 v3.1.20261221 h1:ygP3etAi7dkBKa12PG3Ih4YPxG+BQOoMBFWB5629u+4=' go.sum

export PATH="$PATH:$(go env GOPATH)/bin"
go install golang.org/x/mobile/cmd/gomobile@latest
go install golang.org/x/mobile/cmd/gobind@latest
gomobile init
go mod tidy -v
gomobile bind -v -target=android/arm64,android/arm,android/amd64 -androidapi 26 -trimpath \
  -ldflags='-s -w -buildid= -checklinkname=0' -o libv2ray.aar ./
mkdir -p "$ROOT/android/app/libs"
# Scan the compiled libraries, including all bundled CPU architectures.
# Findings stop the build; the APK is not uploaded for external scanning.
go install golang.org/x/vuln/cmd/govulncheck@v1.9.0
mkdir -p "$ROOT/android/app/libs/security"
go list -m -json all > "$ROOT/android/app/libs/security/go-modules.json"
libraries=$(unzip -Z -1 libv2ray.aar | awk '/^jni\/[^/]+\/libgojni\.so$/')
[ -n "$libraries" ] || { echo "Native libraries missing from AAR" >&2; exit 1; }
while IFS= read -r library; do
  abi=$(echo "$library" | cut -d/ -f2)
  unzip -p libv2ray.aar "$library" > "$WORK/libgojni-$abi.so"
  report="$ROOT/android/app/libs/security/govulncheck-$abi.json"
  govulncheck -mode=binary -json "$WORK/libgojni-$abi.so" > "$report"
  # The JSON mode exits successfully even when it reports findings.
  if ! jq -e -s 'any(.[]; .config.scan_mode == "binary" and .config.scan_level == "symbol") and all(.[]; has("finding") | not)' "$report" >/dev/null; then
    echo "::error::govulncheck reported findings or an invalid binary scan for $abi"
    jq -r -s '[.[] | .finding?.osv | select(. != null)] | unique[]' "$report"
    exit 1
  fi
done <<< "$libraries"

cp libv2ray.aar "$ROOT/android/app/libs/libv2ray.aar"
go list -m -f '{{.Version}}' github.com/xtls/xray-core > "$ROOT/android/app/libs/core-version.txt"

ASSETS="$ROOT/android/app/src/main/assets"
mkdir -p "$ASSETS"
for name in geoip.dat geosite.dat; do
  curl -fsSL --retry 3 -o "$ASSETS/$name" "https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/$name"
done
echo "Готово: libv2ray.aar и базы маршрутизации"
