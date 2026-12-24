#!/bin/sh
# Rebuild src/smali/FFLModMods.smali from src/java/FFLModMods.java.
# Usage: APKTOOL=apktool.jar PLATFORM=.../android-34 BUILD_TOOLS=.../build-tools/34.0.0 sh tools/java2smali.sh
set -eu
cd "$(dirname "$0")/.."
W=$(mktemp -d)
javac -nowarn --release 8 -g:source -cp "$PLATFORM/android.jar" -d "$W/c" src/java/FFLModMods.java
java -cp "$BUILD_TOOLS/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 21 --lib "$PLATFORM/android.jar" --output "$W" "$W"/c/com/square_enix/android_googleplay/ffl_gp/*.class
cat > "$W/B.java" <<'J'
import com.android.tools.smali.baksmali.*;
import com.android.tools.smali.dexlib2.*;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import java.io.File;
import java.nio.file.Files;
public class B { public static void main(String[] a) throws Exception {
    Baksmali.disassembleDexFile(new DexBackedDexFile(new Opcodes(21, -1), Files.readAllBytes(new File(a[0]).toPath()), 0), new File(a[1]), 1, new BaksmaliOptions()); } }
J
javac -nowarn -cp "$APKTOOL" -d "$W" "$W/B.java"
java -cp "$APKTOOL:$W" B "$W/classes.dex" "$W/out"
{ echo '# Generated from src/java/FFLModMods.java by tools/java2smali.sh'; cat "$W"/out/com/square_enix/android_googleplay/ffl_gp/FFLModMods.smali; } > src/smali/FFLModMods.smali
rm -rf "$W"
