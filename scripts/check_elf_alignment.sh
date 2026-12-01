#!/usr/bin/env bash
set -euo pipefail

# Verifies packaged APK or AAB native libraries:
# 1. Lists every bundled .so per ABI and fails if unexpected native libs appear.
# 2. Confirms required ABIs are present (default: armeabi-v7a arm64-v8a x86 x86_64;
#    pass --release to verify ARM release ABIs: armeabi-v7a arm64-v8a).
# 3. Verifies 16 KB (2**14 = 16384) ELF LOAD segment alignment on 64-bit ABIs
#    (arm64-v8a, x86_64) as mandated by Google Play for Android 15/16.

ARTIFACT="${1:-}"
MODE="${2:---debug}"

if [[ -z "$ARTIFACT" || ! -f "$ARTIFACT" ]]; then
  echo "Usage: $0 <path-to.apk|.aab> [--debug|--release]" >&2
  exit 2
fi

for tool in unzip readelf; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    echo "ERROR: Required tool '$tool' not found on PATH." >&2
    exit 2
  fi
done

if [[ "$MODE" == "--release" ]]; then
  REQUIRED_ABIS=("armeabi-v7a" "arm64-v8a")
else
  REQUIRED_ABIS=("armeabi-v7a" "arm64-v8a" "x86" "x86_64")
fi

# Strict allowlist of audited native libraries (all 4 ABIs + 16 KB ELF aligned):
# - libmaplibre.so (org.maplibre.gl:android-sdk-opengl:13.7.1, BSD-2-Clause)
# - libandroidx.graphics.path.so (androidx.graphics:graphics-path, Apache-2.0)
# - libdatastore_shared_counter.so (androidx.datastore:datastore-core-android:1.1.7, Apache-2.0)
ALLOWED_SO_REGEX='^(libmaplibre\.so|libandroidx\.graphics\.path\.so|libdatastore_shared_counter\.so)$'

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

unzip -q "$ARTIFACT" 'lib/*/*.so' 'base/lib/*/*.so' -d "$TMP_DIR" 2>/dev/null || true

LIB_ROOT=""
if [[ -d "$TMP_DIR/lib" ]]; then
  LIB_ROOT="$TMP_DIR/lib"
elif [[ -d "$TMP_DIR/base/lib" ]]; then
  LIB_ROOT="$TMP_DIR/base/lib"
fi

if [[ -z "$LIB_ROOT" ]]; then
  echo "ERROR: No native libraries found inside $ARTIFACT (expected libmaplibre.so)." >&2
  exit 1
fi

FAIL=0

echo "=== ABI Presence Check ($MODE) ==="
for abi in "${REQUIRED_ABIS[@]}"; do
  if [[ ! -d "$LIB_ROOT/$abi" ]]; then
    echo "FAIL: Missing required ABI directory '$abi' in $ARTIFACT" >&2
    FAIL=1
  else
    echo "OK: Found ABI '$abi'"
  fi
done

echo "=== Native .so Allowlist & 16 KB ELF Alignment Check ==="
while IFS= read -r -d '' so_file; do
  abi="$(basename "$(dirname "$so_file")")"
  so_name="$(basename "$so_file")"

  if [[ ! "$so_name" =~ $ALLOWED_SO_REGEX ]]; then
    echo "FAIL: Unexpected native library '$abi/$so_name' (update allowlist only after ABI + 16 KB audit)" >&2
    FAIL=1
  fi

  if [[ "$abi" == "arm64-v8a" || "$abi" == "x86_64" ]]; then
    bad_align="$(readelf -lW "$so_file" | awk '$1 == "LOAD" { align=$NF; if (align != "0x4000" && align != "0x10000") print align }')"
    if [[ -n "$bad_align" ]]; then
      echo "FAIL: $abi/$so_name has non-16KB LOAD alignment: $bad_align" >&2
      FAIL=1
    else
      echo "OK (16KB aligned): $abi/$so_name"
    fi
  else
    echo "OK (32-bit): $abi/$so_name"
  fi
done < <(find "$LIB_ROOT" -type f -name '*.so' -print0 | sort -z)

if [[ "$FAIL" -ne 0 ]]; then
  echo "ELF / ABI verification FAILED." >&2
  exit 1
fi

echo "ELF / ABI verification PASSED for $ARTIFACT."
