#!/usr/bin/env bash
# Builds Wonders of Exercise without Gradle, using the Debian/Ubuntu Android SDK packages:
#   sudo apt install android-sdk android-sdk-platform-23 dalvik-exchange openjdk-17-jdk
# (Or open the project in Android Studio and use Gradle instead.)
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_SDK:-/usr/lib/android-sdk}
ANDROID_JAR=${ANDROID_JAR:-$SDK/platforms/android-23/android.jar}
APP=app/src/main
OUT=build-cli
rm -rf "$OUT"; mkdir -p "$OUT"/{res,gen,classes,dex}

echo "== resources"
aapt2 compile --dir "$APP/res" -o "$OUT/res/compiled.zip"
sed 's#<manifest xmlns:android="http://schemas.android.com/apk/res/android">#<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.pedaltrails">#' \
  "$APP/AndroidManifest.xml" > "$OUT/AndroidManifest.xml"
aapt2 link -I "$ANDROID_JAR" --manifest "$OUT/AndroidManifest.xml" \
  --min-sdk-version 23 --target-sdk-version 28 --version-code 17 --version-name 0.14.1 \
  -A "$APP/assets" --java "$OUT/gen" -o "$OUT/unsigned.apk" "$OUT/res/compiled.zip"

echo "== java"
find "$APP/java" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -nowarn -source 8 -target 8 -bootclasspath "$ANDROID_JAR" -classpath "$ANDROID_JAR" \
  -encoding UTF-8 -Xlint:-options -d "$OUT/classes" @"$OUT/sources.txt"

echo "== dex"
dalvik-exchange --dex --min-sdk-version=23 --output="$OUT/dex/classes.dex" "$OUT/classes"
(cd "$OUT/dex" && zip -q -u ../unsigned.apk classes.dex)

echo "== align + sign"
zipalign -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
KS=${KEYSTORE:-pedaltrails-debug.keystore}
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias pedaltrails \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Wonders of Exercise Debug" >/dev/null 2>&1
fi
apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --ks-key-alias pedaltrails --out WondersOfExercise.apk "$OUT/aligned.apk"
cp web/index.html wonders-of-exercise-preview.html
apksigner verify WondersOfExercise.apk && echo "Built $(pwd)/WondersOfExercise.apk"
