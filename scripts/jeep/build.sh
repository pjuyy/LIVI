#!/usr/bin/env bash
# Builds the 32-bit apk after setup.sh. Trades some speed of the app for much shorter rebuilds,
# RELEASE=1 builds it the way GitHub does.
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
[[ -f "$HOME/.livi-build-env" ]] || { echo "Run scripts/jeep/setup.sh first" >&2; exit 1; }
# shellcheck disable=SC1091
. "$HOME/.livi-build-env"

if [[ "${RELEASE:-}" != 1 ]]; then
  export CARGO_PROFILE_RELEASE_LTO=off
  export CARGO_PROFILE_RELEASE_CODEGEN_UNITS=16
  export CARGO_PROFILE_RELEASE_INCREMENTAL=true
fi

start=$SECONDS
rm -rf "$ROOT/dist"
(cd "$ROOT/native" && cargo xtask package-android)
apk=$(ls "$ROOT"/dist/*.apk)
echo "Built in $(( (SECONDS - start) / 60 )) min $(( (SECONDS - start) % 60 )) s: $apk"

# On Windows, also leave it where the browser would have.
if command -v powershell.exe >/dev/null 2>&1; then
  home=$(powershell.exe -NoProfile -Command '$env:USERPROFILE' | tr -d '\r')
  downloads="$(wslpath "$home")/Downloads"
  if [[ -d "$downloads" ]]; then
    cp "$apk" "$downloads/"
    echo "Copied to your Windows Downloads folder"
  fi
fi
