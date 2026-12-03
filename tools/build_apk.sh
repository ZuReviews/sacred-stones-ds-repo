#!/bin/bash
# Builds "Sacred Stones DS X.Y.apk": the page (assets/), the Java (src/) and the built-in mGBA core (native/, arm64 only).
# After Jack's tools/build_link_apk.sh (SMBA-Dual-Screen-Mods, GPL-2.0-or-later).
# Needs: aapt zipalign apksigner dalvik-exchange a JDK (17+), android.jar (API 33) at $ANDROID_JAR
# (tools/setup_toolchain.sh from Jack's repo fetches it to ~/src/platforms/android-33/).
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
ANDROID_JAR=${ANDROID_JAR:-$HOME/src/platforms/android-33/android.jar}
VER=$(grep -o 'VERSION = "[^"]*"' "$ROOT/src/com/zureviews/sslink/LinkActivity.java" | cut -d'"' -f2)
CODE=$(echo "$VER" | awk -F. '{print $1*1000+$2}')
sed -i "s/android:versionName=\"[^\"]*\"/android:versionName=\"$VER\"/; s/android:versionCode=\"[^\"]*\"/android:versionCode=\"$CODE\"/" "$ROOT/AndroidManifest.xml"
MGBA=${MGBA:-$HOME/src/mgba}
B=$ROOT/out/apk; rm -rf "$B"; mkdir -p "$B/gen" "$B/classes" "$B/lib/arm64-v8a"
# native: the mGBA core + glue (needs tools/setup_toolchain.sh run once for the sysroot and the patched mGBA); rebuilt when a glue file is newer
SO=$ROOT/out/android/libsslink.so
if [ ! -f "$SO" ] || [ -n "$REBUILD_NATIVE" ] || [ -n "$(find "$ROOT/native" -newer "$SO" -name '*.[ch]')" ]; then
  rm -f "$SO"; make -C "$ROOT/native" ROOT="$ROOT" TARGET=android MGBA="$MGBA" -j"$(nproc)" android
fi
cp "$SO" "$B/lib/arm64-v8a/"
aapt package -f -m -J "$B/gen" -M "$ROOT/AndroidManifest.xml" -S "$ROOT/res" -A "$ROOT/assets" -I "$ANDROID_JAR" -F "$B/res.apk"
find "$B/gen" "$ROOT/src" -name '*.java' -printf '"%p"\n' > "$B/sources.txt"
if ! javac -nowarn --release 8 -encoding UTF-8 -cp "$ANDROID_JAR" -d "$B/classes" @"$B/sources.txt" > "$B/javac.log" 2>&1; then
  grep -v "^Note:" "$B/javac.log"; echo "javac failed"; exit 1
fi
dalvik-exchange --dex --min-sdk-version=23 --output="$B/classes.dex" "$B/classes"
cp "$B/res.apk" "$B/unsigned.apk"
(cd "$B" && aapt add unsigned.apk classes.dex >/dev/null && aapt add -0 so unsigned.apk lib/arm64-v8a/libsslink.so >/dev/null)
zipalign -f -p 16 "$B/unsigned.apk" "$B/aligned.apk"
# Signing key and its password stay out of git (tools/*.keystore*). A fresh checkout gets a new key with a random password.
KS=$ROOT/tools/sslink.keystore
if [ ! -f "$KS" ]; then
  [ -f "$KS.pass" ] || { head -c 18 /dev/urandom | base64 | tr -d '/+=' > "$KS.pass"; chmod 600 "$KS.pass"; }
  P=$(cat "$KS.pass")
  keytool -genkeypair -keystore "$KS" -storepass "$P" -keypass "$P" -alias sslink \
    -keyalg RSA -keysize 2048 -validity 20000 -dname "CN=Sacred Stones Link" >/dev/null 2>&1
fi
[ -f "$KS.pass" ] || { echo "missing $KS.pass (the keystore's password, one line)"; exit 1; }
OUT="$ROOT/out/Sacred Stones DS $VER.apk"
apksigner sign --ks "$KS" --ks-pass "file:$KS.pass" --ks-key-alias sslink --out "$OUT" "$B/aligned.apk"
rm -f "$OUT.idsig"
apksigner verify "$OUT" && ls -la "$OUT"
