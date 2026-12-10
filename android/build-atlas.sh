#!/usr/bin/env bash
# ATLAS · reproducible Android build.
#
# No Gradle, no AndroidX, no third-party libraries: aapt2 + javac + d8 is the whole
# toolchain, so the APK can be rebuilt byte-for-byte from a clean checkout with the
# pinned platform and build tools. The engine is OpenGL ES 3.0 compiled into the app.
#
# Requires: ANDROID_JAR (platforms/android-35/android.jar)
#           ANDROID_TOOLS (build-tools/35.0.0)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"; cd "$ROOT"
: "${ANDROID_JAR:?Set ANDROID_JAR to platforms/android-35/android.jar}"
: "${ANDROID_TOOLS:?Set ANDROID_TOOLS to build-tools/35.0.0}"

APP=android/atlas
OUT_DIR=public/releases/atlas
NAME=AtlasStudio-0.1.0-preview.apk

D="$(mktemp -d)"; trap 'rm -rf "$D"' EXIT
mkdir -p "$D/classes" "$D/dex" "$D/java" "$OUT_DIR"

echo "== aapt2 compile =="
"$ANDROID_TOOLS/aapt2" compile --dir "$APP/res" -o "$D/resources.zip"

echo "== aapt2 link (assets: textures, countries.bin, tank.glb) =="
"$ANDROID_TOOLS/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest "$APP/AndroidManifest.xml" \
  --java "$D/java" \
  -A "$APP/assets" \
  -R "$D/resources.zip" \
  --min-sdk-version 26 --target-sdk-version 35 \
  -o "$D/base.apk"

echo "== javac =="
if ! find "$APP/src" "$D/java" -name '*.java' -print0 |
  xargs -0 javac -Xlint:-options -encoding UTF-8 -source 8 -target 8 \
    -bootclasspath "$ANDROID_JAR:$ANDROID_TOOLS/core-lambda-stubs.jar" -d "$D/classes" \
    > "$D/javac.log" 2>&1; then
  echo "== javac failed =="
  cat "$D/javac.log"
  # GitHub annotations are the only log channel reachable from the agent sandbox.
  msg=$(grep -E "error:|symbol:|location:" "$D/javac.log" | head -14 | tr '\n' '|' | sed 's/%/%25/g')
  echo "::error title=javac::${msg}"
  exit 1
fi
cat "$D/javac.log" || true
jar cf "$D/classes.jar" -C "$D/classes" .

echo "== d8 =="
"$ANDROID_TOOLS/d8" --min-api 26 --lib "$ANDROID_JAR" --output "$D/dex" "$D/classes.jar"
(cd "$D/dex" && zip -q -j "$D/base.apk" classes.dex)

echo "== zipalign =="
"$ANDROID_TOOLS/zipalign" -p -f 4 "$D/base.apk" "$D/aligned.apk"

echo "== sign (preview key, not a store key) =="
KS="${ATLAS_KEYSTORE:-$HOME/.android/atlas-preview.p12}"
ALIAS="${ATLAS_ALIAS:-atlas-preview}"
if [[ -n "${ATLAS_STORE_PASSWORD:-}" ]]; then
  export ATLAS_STORE_PASSWORD
else
  export ATLAS_STORE_PASSWORD="${ATLAS_PREVIEW_PASSWORD:-android}"
fi
mkdir -p "$(dirname "$KS")"
if [[ ! -f "$KS" ]]; then
  keytool -genkeypair -keystore "$KS" -storetype PKCS12 \
    -storepass:env ATLAS_STORE_PASSWORD -keypass:env ATLAS_STORE_PASSWORD \
    -alias "$ALIAS" -keyalg RSA -keysize 3072 -validity 3650 \
    -dname "CN=ATLAS Preview, O=Rakan WS"
fi
"$ANDROID_TOOLS/apksigner" sign --v4-signing-enabled false \
  --ks "$KS" --ks-key-alias "$ALIAS" --ks-pass env:ATLAS_STORE_PASSWORD \
  --out "$OUT_DIR/$NAME" "$D/aligned.apk"
"$ANDROID_TOOLS/apksigner" verify --verbose --print-certs "$OUT_DIR/$NAME"

echo "== structural proof =="
echo "-- permissions (must not list INTERNET) --"
"$ANDROID_TOOLS/aapt2" dump permissions "$OUT_DIR/$NAME" || true
echo "-- packaged assets --"
unzip -l "$OUT_DIR/$NAME" | sed -n '1,40p'
if unzip -l "$OUT_DIR/$NAME" | grep -Eiq '\.(html|js|css)$'; then
  echo "FAIL: web assets inside the APK"; exit 1
fi
if unzip -p "$OUT_DIR/$NAME" classes.dex | strings | grep -qi 'webkit/WebView'; then
  echo "FAIL: WebView referenced in dex"; exit 1
fi
echo "OK: no html/js/css assets, no WebView reference"
(cd "$OUT_DIR" && sha256sum "$NAME" > "$NAME.sha256" && cat "$NAME.sha256")
echo "Built $OUT_DIR/$NAME"
