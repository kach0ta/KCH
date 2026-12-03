#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ANDROID_JAR="${ANDROID_JAR:-/data/data/com.termux/files/usr/share/android-sdk/platforms/android-34/android.jar}"
OUT="$ROOT/dist"
BUILD="$ROOT/build/android"
MANIFEST="$ROOT/app/src/main/AndroidManifest.xml"
README="$ROOT/README.md"

for tool in aapt javac d8 zip zipalign apksigner keytool; do
  command -v "$tool" >/dev/null 2>&1 || { echo "Missing tool: $tool"; exit 1; }
done
[ -f "$ANDROID_JAR" ] || { echo "android.jar not found: $ANDROID_JAR"; exit 1; }

# Bump the Android version before compiling. Roll it back if any build step fails.
TMP_DIR="$(mktemp -d)"
cp "$MANIFEST" "$TMP_DIR/AndroidManifest.xml"
[ ! -f "$README" ] || cp "$README" "$TMP_DIR/README.md"
BUILD_OK=0
cleanup() {
  status=$?
  if [ "$BUILD_OK" -ne 1 ]; then
    cp "$TMP_DIR/AndroidManifest.xml" "$MANIFEST"
    [ ! -f "$TMP_DIR/README.md" ] || cp "$TMP_DIR/README.md" "$README"
    echo "Build failed; version bump rolled back."
  fi
  rm -rf "$TMP_DIR"
  exit "$status"
}
trap cleanup EXIT

OLD_CODE="$(sed -nE 's/.*android:versionCode="([0-9]+)".*/\1/p' "$MANIFEST" | head -n 1)"
OLD_NAME="$(sed -nE 's/.*android:versionName="([0-9]+\.[0-9]+\.[0-9]+)".*/\1/p' "$MANIFEST" | head -n 1)"
if [ -z "$OLD_CODE" ] || [ -z "$OLD_NAME" ]; then
  echo "Could not read versionCode/versionName from $MANIFEST"
  exit 1
fi
NEW_CODE=$((OLD_CODE + 1))
IFS='.' read -r MAJOR MINOR PATCH <<< "$OLD_NAME"
NEW_PATCH=$((PATCH + 1))
NEW_NAME="$MAJOR.$MINOR.$NEW_PATCH"
sed -i -E "s/android:versionCode=\"$OLD_CODE\"/android:versionCode=\"$NEW_CODE\"/; s/android:versionName=\"$OLD_NAME\"/android:versionName=\"$NEW_NAME\"/" "$MANIFEST"
if [ -f "$README" ]; then
  sed -i -E "s/(\*\*Android version:\*\* \x60)[0-9]+\.[0-9]+\.[0-9]+(\x60 \(\x60versionCode )[0-9]+/\1$NEW_NAME\2$NEW_CODE/" "$README"
fi
echo "Building K.C.H. v$NEW_NAME (versionCode $NEW_CODE)"

KEYSTORE_DIR="$HOME/.config/kch"
KEYSTORE="$KEYSTORE_DIR/debug.keystore"
mkdir -p "$KEYSTORE_DIR"
# Preserve the existing local signing identity when upgrading from older project builds.
if [ ! -f "$KEYSTORE" ] && [ -f "$BUILD/debug.keystore" ]; then
  cp "$BUILD/debug.keystore" "$KEYSTORE"
fi
rm -rf "$BUILD"
mkdir -p "$BUILD/classes" "$BUILD/dex" "$OUT"
aapt package -f -M "$MANIFEST" -I "$ANDROID_JAR" -F "$BUILD/base.apk"
mapfile -d '' JAVA_FILES < <(find "$ROOT/app/src/main/java" -type f -name '*.java' -print0)
if [ "${#JAVA_FILES[@]}" -eq 0 ]; then
  echo "No Java source files found"
  exit 1
fi
javac --release 8 -classpath "$ANDROID_JAR" -d "$BUILD/classes" "${JAVA_FILES[@]}"
mapfile -d '' CLASS_FILES < <(find "$BUILD/classes" -type f -name '*.class' -print0)
if [ "${#CLASS_FILES[@]}" -eq 0 ]; then
  echo "No compiled .class files found"
  exit 1
fi
d8 --min-api 23 --lib "$ANDROID_JAR" --output "$BUILD/dex" "${CLASS_FILES[@]}"
cp "$BUILD/base.apk" "$BUILD/unsigned.apk"
(cd "$BUILD/dex" && zip -q "$BUILD/unsigned.apk" classes.dex)
zipalign -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -alias kchdebug -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=KCH Debug,O=Kach0ta,C=XX"
fi
apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android --out "$OUT/KCH-debug.apk" "$BUILD/aligned.apk"
apksigner verify "$OUT/KCH-debug.apk"

# Copy the finished APK to Android Downloads and refresh the media index.
if [ -d "$HOME/storage/downloads" ]; then
  cp "$OUT/KCH-debug.apk" "$HOME/storage/downloads/KCH-debug.apk"
  command -v termux-media-scan >/dev/null 2>&1 && termux-media-scan "$HOME/storage/downloads/KCH-debug.apk" >/dev/null 2>&1 || true
fi

BUILD_OK=1
echo "Built: $OUT/KCH-debug.apk"
echo "Version: v$NEW_NAME (versionCode $NEW_CODE)"
