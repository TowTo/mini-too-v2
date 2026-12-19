#!/usr/bin/env bash
# 不依赖 Gradle，直接用构建工具链把 APK 打出来。
set -euo pipefail

SDK="${ANDROID_SDK:-/opt/android-sdk}"
BT="$SDK/build-tools/34.0.0"
JAR="$SDK/platforms/android-34/android.jar"
ROOT="$(cd "$(dirname "$0")" && pwd)"
OUT="$ROOT/build"

cd "$ROOT"
rm -rf "$OUT" gen
mkdir -p "$OUT/classes" "$OUT/dex" gen

echo "== aapt2 compile =="
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"

echo "== aapt2 link =="
"$BT/aapt2" link \
  -o "$OUT/base.apk" \
  -I "$JAR" \
  --manifest AndroidManifest.xml \
  -A assets \
  --java gen \
  --min-sdk-version 24 \
  --target-sdk-version 34 \
  --version-code 58 \
  --version-name 58 \
  "$OUT/res.zip"

echo "== javac =="
find src gen -name '*.java' > "$OUT/sources.txt"
javac -nowarn -source 11 -target 11 -encoding UTF-8 \
  -classpath "$JAR" \
  -d "$OUT/classes" \
  @"$OUT/sources.txt"

echo "== d8 =="
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$BT/d8" --lib "$JAR" --min-api 24 --output "$OUT/dex" @"$OUT/classes.txt"

echo "== package =="
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -X "$OUT/unsigned.apk" classes.dex)
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "== sign =="
KS="$ROOT/minitoo.jks"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -alias minitoo -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass minitoo123 -keypass minitoo123 \
    -dname "CN=MiniToo Printer, O=Yunbuilds, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign \
  --ks "$KS" --ks-pass pass:minitoo123 --key-pass pass:minitoo123 \
  --out "$ROOT/mini-too.apk" \
  "$OUT/aligned.apk"

echo "== verify =="
"$BT/apksigner" verify --print-certs "$ROOT/mini-too.apk" | head -5
ls -lh "$ROOT/mini-too.apk"
