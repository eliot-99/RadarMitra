#!/bin/bash
# Build RadarMitra.apk natively without Gradle/Flutter: aapt2 + Kotlin compiler (embeddable) + d8.
# Same package (com.radarmmitra.radarmmitra) and same signing keystore as the Flutter
# builds, so this installs as an update over v1.0.2.
set -e
cd "$(dirname "$0")"
SDK="${ANDROID_SDK:-$HOME/workspace/tools/android-build/sdk}"
JDK="${JAVA_HOME:-$HOME/workspace/tools/android-build/jdk}"
GRADLE_LIB="$HOME/workspace/tools/android-build/gradle-8.11.1/lib"
export PATH="$JDK/bin:$PATH"
BT="$SDK/build-tools/34.0.0"; JAR="$SDK/platforms/android-34/android.jar"
rm -rf build/classes build/gen build/dex
mkdir -p build/classes build/gen build/dex ../dist
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/app-unsigned.apk -I "$JAR" --manifest AndroidManifest.xml \
  --java build/gen --min-sdk-version 26 --target-sdk-version 34 build/res.zip
"$JDK/bin/javac" -cp "$JAR" -d build/classes $(find build/gen -name '*.java')
java -cp "$GRADLE_LIB/kotlin-compiler-embeddable-2.0.20.jar:$GRADLE_LIB/kotlin-stdlib-2.0.20.jar:$GRADLE_LIB/annotations-24.0.1.jar:$GRADLE_LIB/kotlinx-coroutines-core-jvm-1.6.4.jar:$GRADLE_LIB/trove4j-1.0.20200330.jar" \
  org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -classpath "$JAR:build/classes:$GRADLE_LIB/kotlin-stdlib-2.0.20.jar" -jvm-target 1.8 -no-stdlib -no-reflect \
  -d build/classes $(find src -name '*.kt') 2>&1 | grep -v '^warning:' || true
test -f build/classes/com/radarmmitra/radarmmitra/MainActivity.class
"$BT/d8" --lib "$JAR" --min-api 26 --output build/dex \
  $(find build/classes -name '*.class') "$GRADLE_LIB/kotlin-stdlib-2.0.20.jar"
cd build
for d in dex/classes*.dex; do
  n=$(basename "$d")
  cp "$d" "$n" && zip -q app-unsigned.apk "$n" && rm "$n"
done
cd ..
"$BT/zipalign" -f 4 build/app-unsigned.apk build/app-aligned.apk
# Signing: same keystore as Flutter builds; passwords read from ../android/key.properties
# (gitignored), never hard-coded here.
KS=../android/radarmmitra.keystore
KS_PASS=$(grep '^storePassword=' ../android/key.properties | cut -d= -f2-)
KEY_PASS=$(grep '^keyPassword=' ../android/key.properties | cut -d= -f2-)
KEY_ALIAS=$(grep '^keyAlias=' ../android/key.properties | cut -d= -f2-)
"$BT/apksigner" sign --min-sdk-version 26 --v1-signing-enabled true --v2-signing-enabled true \
  --v3-signing-enabled true --ks "$KS" --ks-pass "pass:$KS_PASS" \
  --key-pass "pass:$KEY_PASS" --ks-key-alias "$KEY_ALIAS" \
  --out ../dist/RadarMitra-v1.4.1.apk build/app-aligned.apk
"$BT/apksigner" verify ../dist/RadarMitra-v1.4.1.apk && ls -lh ../dist/RadarMitra-v1.4.1.apk
sha256sum ../dist/RadarMitra-v1.4.1.apk
