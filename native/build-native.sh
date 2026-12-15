#!/usr/bin/env sh
set -eu

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
SRC="$REPO_ROOT/src/main/c/native_math.c"
INC="$REPO_ROOT/src/main/c"
BUILD_DIR="$SCRIPT_DIR/build"

mkdir -p "$BUILD_DIR"

OS_NAME="$(uname -s)"
case "$OS_NAME" in
    Darwin)
        OUT="$BUILD_DIR/libnative_math.dylib"
        FLAGS="-dynamiclib -fPIC"
        ;;
    MINGW*|MSYS*|CYGWIN*)
        OUT="$BUILD_DIR/native_math.dll"
        FLAGS="-shared"
        ;;
    *)
        OUT="$BUILD_DIR/libnative_math.so"
        FLAGS="-shared -fPIC"
        ;;
esac

CC_BIN="${CC:-}"
if [ -z "$CC_BIN" ]; then
    if command -v gcc >/dev/null 2>&1; then
        CC_BIN="gcc"
    elif command -v clang >/dev/null 2>&1; then
        CC_BIN="clang"
    elif command -v cc >/dev/null 2>&1; then
        CC_BIN="cc"
    else
        echo "Error: no C compiler (gcc, clang, or cc) found in PATH." >&2
        exit 1
    fi
fi

"$CC_BIN" -std=c11 -O2 -Wall -Wextra -Werror -pedantic $FLAGS -I"$INC" "$SRC" -o "$OUT" -lm
echo "Built shared library: $OUT"
