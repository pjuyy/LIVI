#!/usr/bin/env bash
# Sets up Ubuntu 24.04, WSL included, to build the 32-bit apk. The same recipe as
# .github/workflows/jeep.yml. Safe to run again, finished parts are skipped.
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
SDK="$HOME/android-sdk"
ENV_FILE="$HOME/.livi-build-env"
TOOLS=commandlinetools-linux-13114758_latest.zip
SKIA_NDK=27.3.13750724
BUNDLE="$ROOT/assets/gstreamer/android-armv7"

say() { printf '\n== %s\n' "$*"; }
prop() { sed -n "s/^livi.$1=//p" "$ROOT/android/gradle.properties"; }

. /etc/os-release
[[ "$VERSION_ID" == 24.04 ]] || { echo "This needs Ubuntu 24.04, this is $PRETTY_NAME" >&2; exit 1; }
[[ "$(uname -m)" == x86_64 ]] || { echo "This needs an Intel or AMD computer" >&2; exit 1; }
case "$ROOT" in
  /mnt/*) echo "Clone LIVI into the Linux home folder instead of $ROOT, building there is far slower" >&2; exit 1 ;;
esac
free=$(df -Pk "$HOME" | awk 'NR == 2 { print int($4 / 1024 / 1024) }')
(( free >= 30 )) || { echo "Needs about 30 GB free, there are $free" >&2; exit 1; }

say "Packages (asks for your Linux password)"
sudo apt-get update
sudo apt-get install -y --no-install-recommends \
  build-essential ca-certificates clang cmake curl git libglib2.0-dev-bin ninja-build \
  openjdk-21-jdk-headless perl pipx pkg-config python3 unzip xz-utils zip
if ! ls /usr/lib/llvm-21/lib/libclang* >/dev/null 2>&1; then
  curl -fsSL --retry 5 https://apt.llvm.org/llvm-snapshot.gpg.key \
    | sudo tee /etc/apt/trusted.gpg.d/apt.llvm.org.asc >/dev/null
  echo "deb https://apt.llvm.org/noble/ llvm-toolchain-noble-21 main" \
    | sudo tee /etc/apt/sources.list.d/llvm.list >/dev/null
  sudo apt-get update
  sudo apt-get install -y --no-install-recommends libclang1-21
fi
export PATH="$HOME/.local/bin:$HOME/.cargo/bin:$PATH"
command -v meson >/dev/null || pipx install meson

say "Rust"
command -v rustup >/dev/null \
  || curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y --profile minimal
(cd "$ROOT" && rustup toolchain install && rustup target add armv7-linux-androideabi)
command -v cargo-ndk >/dev/null || (cd "$ROOT" && cargo install cargo-ndk --version 4.1.2 --locked)

say "Android tools (read and accept Google's licenses when asked)"
manager="$SDK/cmdline-tools/latest/bin/sdkmanager"
if [[ ! -x "$manager" ]]; then
  tmp=$(mktemp -d)
  curl -fL --retry 5 -o "$tmp/tools.zip" "https://dl.google.com/android/repository/$TOOLS"
  unzip -q "$tmp/tools.zip" -d "$tmp"
  mkdir -p "$SDK/cmdline-tools"
  mv "$tmp/cmdline-tools" "$SDK/cmdline-tools/latest"
  rm -rf "$tmp"
fi
"$manager" --licenses
"$manager" "platforms;android-$(prop compileSdk).0" "build-tools;$(prop compileSdk).0.0" \
  "ndk;$(prop ndk)" "ndk;$SKIA_NDK"

cat > "$ENV_FILE" <<ENV
export PATH="\$HOME/.local/bin:\$HOME/.cargo/bin:\$PATH"
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_HOME="$SDK"
export ANDROID_NDK_HOME="$SDK/ndk/$(prop ndk)"
export ANDROID_NDK_ROOT="$SDK/ndk/$(prop ndk)"
export ANDROID_NDK="$SDK/ndk/$SKIA_NDK"
export LIBCLANG_PATH=/usr/lib/llvm-21/lib
export ANDROID_ABI=armeabi-v7a
export LIVI_ANDROID_ABI=armeabi-v7a
ENV
# shellcheck disable=SC1090
. "$ENV_FILE"

say "Video library"
if [[ "$(cat "$BUNDLE/.fetched" 2>/dev/null || true)" == local ]]; then
  echo "already built"
else
  version=$(tr -d '[:space:]' < "$ROOT/assets/gstreamer/android-arm64/version.txt")
  base="https://gstreamer.freedesktop.org/data/pkg/android/$version"
  sdk="gstreamer-1.0-android-universal-$version.tar.xz"
  work="$HOME/.cache/livi-gstreamer"
  mkdir -p "$work"
  (
    cd "$work"
    curl -fL -C - --retry 10 --retry-delay 5 -o "$sdk" "$base/$sdk"
    curl -fsSL --retry 5 "$base/$sdk.sha256sum" | sha256sum -c -
    tar -xJf "$sdk" armv7
  )
  bash "$ROOT/scripts/gstreamer/build-faad-android.sh" "$work/armv7" "$work/faad"
  FAAD_DIR="$work/faad" bash "$ROOT/scripts/gstreamer/package-android.sh" "$work/armv7" "$BUNDLE"
  bash "$ROOT/scripts/gstreamer/smoke-test-android.sh" "$BUNDLE"
  echo local | tee "$BUNDLE/sha256.txt" > "$BUNDLE/.fetched"
  rm -rf "$work"
fi

say "Ready. Build with: scripts/jeep/build.sh"
