#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
NDK_DIR="${ANDROID_NDK_HOME:-$(ls -d "$HOME"/Library/Android/sdk/ndk/* 2>/dev/null | sort -V | tail -n 1)}"
CC_BIN="$NDK_DIR/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android31-clang"
OUT_SO="$REPO_ROOT/android/app/src/main/jniLibs/arm64-v8a/libtsbridge.so"

mkdir -p "$(dirname "$OUT_SO")"
cd "$SCRIPT_DIR"

echo "Building libtsbridge.so (arm64-v8a) using $CC_BIN ..."
CGO_ENABLED=1 \
GOOS=android \
GOARCH=arm64 \
CC="$CC_BIN" \
go build -buildmode=c-shared -trimpath -ldflags="-s -w" -o "$OUT_SO" .

rm -f "${OUT_SO%.so}.h"
ls -lh "$OUT_SO"
