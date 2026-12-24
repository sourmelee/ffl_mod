#!/bin/sh
# Build the manager APK without Gradle (Linux; for machines that cannot reach Maven Central).
# The published APK is built by .github/workflows/release.yml. This one is for checks and test builds.
#
# Usage: BUILD_TOOLS=.../build-tools/34.0.0 PLATFORM=.../android-34 KOTLIN=.../kotlinc APKSIG=.../apksig-8.5.2.jar \
#          sh tools/build-manager-local.sh OUTPUT_FOLDER
#   PATCH_DIR=folder   put files.json, fflmod.dex and libfflmod.so into the APK (a test build that needs no release)
#   VERSION_NAME=name  override versionName
#   KS=keystore KS_PASS=... KS_ALIAS=...   sign the result; without KS it stays unsigned (manager-unsigned.apk)
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
mkdir -p "$1"; OUT=$(cd "$1" && pwd)
W=$OUT/work; rm -rf "$W"; mkdir -p "$W/classes" "$W/gen" "$W/dex" "$W/assets"
MAIN=$ROOT/manager/app/src/main
JAR=$PLATFORM/android.jar
G=$ROOT/manager/app/build.gradle.kts
CODE=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' "$G")
NAME=${VERSION_NAME:-$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' "$G")}
sed 's|<manifest |<manifest package="io.github.fflmod.fflmod" |' "$MAIN/AndroidManifest.xml" > "$W/AndroidManifest.xml"
cp "$MAIN"/assets/* "$W/assets/"
if [ -n "${PATCH_DIR:-}" ]; then
  mkdir -p "$W/assets/patch"
  cp "$PATCH_DIR/files.json" "$PATCH_DIR/fflmod.dex" "$PATCH_DIR/libfflmod.so" "$W/assets/patch/"
fi
"$BUILD_TOOLS/aapt2" compile --dir "$MAIN/res" -o "$W/res.zip"
"$BUILD_TOOLS/aapt2" link -o "$W/app.apk" --manifest "$W/AndroidManifest.xml" -I "$JAR" --java "$W/gen" \
  --min-sdk-version 24 --target-sdk-version 34 --version-code "$CODE" --version-name "$NAME" \
  --auto-add-overlay -A "$W/assets" "$W/res.zip"
find "$MAIN/java" "$W/gen" -name '*.java' > "$W/java.txt"
javac -nowarn --release 17 -encoding UTF-8 -cp "$JAR:$APKSIG" -d "$W/classes" @"$W/java.txt"
STD=$KOTLIN/lib/kotlin-stdlib.jar
java -cp "$KOTLIN/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -jvm-target 17 -no-stdlib -no-reflect \
  -cp "$JAR:$STD:$APKSIG" -d "$W/classes" "$MAIN/java" "$W/gen"
(cd "$W/classes" && jar cf "$W/classes.jar" .)
java -cp "$BUILD_TOOLS/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 24 --lib "$JAR" --output "$W/dex" \
  "$W/classes.jar" "$STD" "$APKSIG"
(cd "$W/dex" && zip -q "$W/app.apk" *.dex)
"$BUILD_TOOLS/zipalign" -f 4 "$W/app.apk" "$OUT/manager-unsigned.apk"
if [ -n "${KS:-}" ]; then
  java -jar "$BUILD_TOOLS/lib/apksigner.jar" sign --ks "$KS" --ks-key-alias "$KS_ALIAS" --ks-pass "pass:$KS_PASS" \
    --out "$OUT/fflmod-manager-$NAME.apk" "$OUT/manager-unsigned.apk"
fi
ls -l "$OUT"/*.apk
