#!/bin/sh
# PURPLE EDIT: builds the Dick Print app with the Android SDK tools only.
# Usage: build.sh out.apk version, with the signing key in KEY (a password free of quotes in KEYPASS)
set -e
OUT=$(realpath -m "$1"); V=$2; cd "$(dirname "$0")"
BT=${BT:-$(ls -d "$ANDROID_HOME"/build-tools/[0-9]* | grep -E '/[0-9.]+$' | sort -V | tail -1)}
JAR=${JAR:-$(ls "$ANDROID_HOME"/platforms/android-*/android.jar | grep -E 'android-[0-9]+/' | sort -V | tail -1)}
T=$(mktemp -d); mkdir "$T/cls" "$T/assets"; cp ../site/app.html "$T/assets/"
"$BT/aapt2" compile --dir res -o "$T/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml --version-code "$V" --version-name "$V" -A "$T/assets" -o "$T/a.apk" "$T/res.zip"
javac -source 11 -target 11 -classpath "$JAR" -d "$T/cls" src/app/dickprint/*.java
"$BT/d8" --release --min-api 26 --lib "$JAR" --output "$T" $(find "$T/cls" -name '*.class')
(cd "$T" && zip -q a.apk classes.dex)
"$BT/zipalign" -f 4 "$T/a.apk" "$T/b.apk"
"$BT/apksigner" sign --ks "$KEY" --ks-type PKCS12 --ks-pass env:KEYPASS --out "$OUT" "$T/b.apk"
"$BT/apksigner" verify --verbose "$OUT"; "$BT/aapt2" dump badging "$OUT" | head -3; ls -la "$OUT"
