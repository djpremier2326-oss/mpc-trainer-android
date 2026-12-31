#!/bin/sh
# Linux, JDK 17, Android build-tools 35, unzip and GNU readelf.
set -eu
cd "$(dirname "$0")/.."
apk=${1:-app/build/outputs/apk/debug/app-debug.apk}
tools="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME}}/build-tools/35.0.0"
work=$(mktemp -d)
trap 'rm -f "$work/libsmoky.so" "$work/symbols" "$work/headers" "$work/signer" "$work/manifest"; rmdir "$work"' EXIT
"$tools/apksigner" verify --verbose --print-certs "$apk" > "$work/signer"
grep -E 'Verified using v2|certificate SHA-256 digest' "$work/signer"
if [ -n "${EXPECTED_CERT_SHA256:-}" ]; then
    grep -Fxq "Signer #1 certificate SHA-256 digest: $EXPECTED_CERT_SHA256" "$work/signer"
fi
"$tools/zipalign" -c -P 16 4 "$apk"
"$tools/aapt" dump badging "$apk" > "$work/manifest"
version=$(sed -n 's/.*versionName = "\(.*\)"/\1/p' app/build.gradle.kts)
code=$(sed -n 's/.*versionCode = \([0-9]*\)/\1/p' app/build.gradle.kts)
grep -F "package: name='studio.smoky' versionCode='$code' versionName='$version'" "$work/manifest"
grep -F "sdkVersion:'30'" "$work/manifest"
grep -F "launchable-activity: name='studio.smoky.MainActivity'" "$work/manifest"
grep -F "uses-permission: name='android.permission.RECORD_AUDIO'" "$work/manifest"
if grep -Fq android.permission.INTERNET "$work/manifest"; then
    echo "Unexpected network permission" >&2
    exit 1
fi
methods=$(sed -n 's/.*external fun \([a-zA-Z0-9]*\)(.*/\1/p' app/src/main/java/studio/smoky/Native.kt)
test -n "$methods"
for abi in arm64-v8a armeabi-v7a x86_64; do
    unzip -p "$apk" "lib/$abi/libsmoky.so" > "$work/libsmoky.so"
    readelf --dyn-syms --wide "$work/libsmoky.so" > "$work/symbols"
    readelf -lW "$work/libsmoky.so" > "$work/headers"
    count=0
    for method in $methods; do
        grep -Eq "[[:space:]]Java_studio_smoky_Native_${method}$" "$work/symbols"
        count=$((count+1))
    done
    loads=$(awk '$1 == "LOAD" {print $NF}' "$work/headers")
    test -n "$loads"
    for align in $loads; do test "$((align))" -ge 16384; done
    echo "$abi verified $count JNI symbols and 16 KiB segment alignment"
done
sha256sum "$apk"
