#!/usr/bin/env bash
# Builds llama.cpp's llama-server for Android arm64 and places it in app/src/main/jniLibs/arm64-v8a.
#
#   ./scripts/build-engine.sh <path-to-llama.cpp>
#
# Needs: Android NDK (ANDROID_NDK_HOME or ANDROID_NDK_LATEST_HOME), cmake, ninja.
#
# Every ARM CPU variant is built (armv8.0 ... armv9.2 + SME). ggml picks the fastest one the
# phone supports at runtime, so a single APK is fast on new phones and still runs on old ones.
# The executable is renamed to libllama_server.so so Android extracts it with the other native
# libraries (only lib*.so files are extracted, and only nativeLibraryDir may hold executables).
set -euo pipefail

LLAMA_DIR=${1:-llama.cpp}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=${OUT:-$ROOT/app/src/main/jniLibs/arm64-v8a}
BUILD=${BUILD:-$ROOT/build-android}
API=${ANDROID_API:-28}
KLEIDIAI=${KLEIDIAI:-ON}
HOST_TEST=${HOST_TEST:-0}   # 1 = build for this machine instead (only to test this script)

NDK=${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK:-}}}
if [ "$HOST_TEST" != 1 ] && [ ! -f "$NDK/build/cmake/android.toolchain.cmake" ]; then
  echo "Android NDK not found. Set ANDROID_NDK_HOME." >&2
  exit 1
fi

common=(
  -DCMAKE_BUILD_TYPE=Release
  -DBUILD_SHARED_LIBS=ON
  -DGGML_NATIVE=OFF
  -DGGML_BACKEND_DL=ON
  -DGGML_CPU_ALL_VARIANTS=ON
  -DGGML_OPENMP=OFF
  -DGGML_LLAMAFILE=OFF
  -DLLAMA_OPENSSL=OFF
  -DLLAMA_BUILD_TESTS=OFF
  -DLLAMA_BUILD_EXAMPLES=OFF
)
if [ "$HOST_TEST" = 1 ]; then
  platform=(-DCMAKE_PLATFORM_NO_VERSIONED_SONAME=1)  # mimic Android's unversioned sonames
  STRIP=strip
  READELF=readelf
  SYSLIBS="libc.so.6 libm.so.6 libstdc++.so.6 libgcc_s.so.1 ld-linux-x86-64.so.2"
else
  TC=$NDK/toolchains/llvm/prebuilt/linux-x86_64
  platform=(
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake"
    -DANDROID_ABI=arm64-v8a
    -DANDROID_PLATFORM=android-$API
    -DANDROID_STL=c++_shared
    -DGGML_CPU_KLEIDIAI=$KLEIDIAI
  )
  STRIP=$TC/bin/llvm-strip
  READELF=$TC/bin/llvm-readelf
  SYSLIBS="libc.so libm.so libdl.so liblog.so libandroid.so"
fi

echo "==> configure ($([ "$HOST_TEST" = 1 ] && echo host || echo "android-$API arm64, KleidiAI=$KLEIDIAI"))"
cmake -S "$LLAMA_DIR" -B "$BUILD" -G Ninja "${common[@]}" "${platform[@]}"

variants=$(ninja -C "$BUILD" -t targets all | grep -o '^ggml-cpu-[A-Za-z0-9_.]*' | sort -u \
  | grep -E "${VARIANT_FILTER:-.}" | tr '\n' ' ')
echo "==> CPU variants: $variants"
cmake --build "$BUILD" --target llama-server $variants -j "$(nproc)"

echo "==> collect into $OUT"
rm -rf "$OUT"
mkdir -p "$OUT"
cp "$BUILD/bin/llama-server" "$OUT/libllama_server.so"
for f in "$BUILD"/bin/lib*.so; do
  cp -L "$f" "$OUT/"
done
if [ "$HOST_TEST" != 1 ]; then
  cp "$TC/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$OUT/"
fi
"$STRIP" --strip-unneeded "$OUT"/*.so || true

echo "==> verify every NEEDED library is packaged"
fail=0
for f in "$OUT"/*.so; do
  for dep in $("$READELF" -d "$f" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p'); do
    if [ -f "$OUT/$dep" ] || [[ " $SYSLIBS " == *" $dep "* ]]; then continue; fi
    echo "   MISSING: $(basename "$f") needs $dep" >&2
    fail=1
  done
done
n_cpu=$(ls "$OUT" | grep -c '^libggml-cpu-' || true)
if [ "$n_cpu" -lt 1 ]; then echo "   no CPU backend variants built" >&2; fail=1; fi
[ "$fail" = 0 ] || exit 1

ls -la "$OUT"
du -sh "$OUT"
echo "==> engine ready: $n_cpu CPU variants"
