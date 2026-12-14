#!/bin/bash
# Manual release APK build (Gradle daemon cannot run in this environment).
# Flutter AOT + assets via `flutter assemble`, then aapt2 + Kotlin + d8.
set -e
cd "$(dirname "$0")"
SDK="$HOME/workspace/tools/android-build/sdk"
JDK="$HOME/workspace/tools/android-build/jdk"
FLUTTER="$HOME/workspace/tools/flutter/bin/flutter"
ENGINE="$HOME/workspace/tools/flutter/bin/cache/artifacts/engine"
GRADLE_LIB="$HOME/workspace/tools/android-build/gradle-8.11.1/lib"
export PATH="$JDK/bin:$PATH"
BT="$SDK/build-tools/34.0.0"; JAR="$SDK/platforms/android-34/android.jar"
VERSION=$(grep '^version:' pubspec.yaml | awk '{print $2}' | cut -d+ -f1)
VCODE=$(grep '^version:' pubspec.yaml | awk '{print $2}' | cut -d+ -f2)

"$FLUTTER" assemble -dTargetPlatform=android-arm64 -dBuildMode=release -o build/manual \
  android_aot_bundle_release_android-arm64 release_bundle_android-arm64_assets >/dev/null
"$FLUTTER" assemble -dTargetPlatform=android-arm -dBuildMode=release -o build/manual-android-arm \
  android_aot_bundle_release_android-arm >/dev/null
"$FLUTTER" assemble -dTargetPlatform=android-x64 -dBuildMode=release -o build/manual-android-x64 \
  android_aot_bundle_release_android-x64 >/dev/null

mkdir -p build/manual-apk/androidx
# AndroidX runtime (FlutterActivity extends ComponentActivity); download once
for a in "androidx/activity/activity/1.8.2/activity-1.8.2.aar" "androidx/lifecycle/lifecycle-common/2.7.0/lifecycle-common-2.7.0.jar" "androidx/lifecycle/lifecycle-runtime/2.7.0/lifecycle-runtime-2.7.0.aar" "androidx/lifecycle/lifecycle-viewmodel/2.7.0/lifecycle-viewmodel-2.7.0.aar" "androidx/lifecycle/lifecycle-viewmodel-savedstate/2.7.0/lifecycle-viewmodel-savedstate-2.7.0.aar" "androidx/savedstate/savedstate/1.2.1/savedstate-1.2.1.aar" "androidx/core/core/1.12.0/core-1.12.0.aar" "androidx/annotation/annotation-jvm/1.7.0/annotation-jvm-1.7.0.jar" "androidx/collection/collection-jvm/1.4.0/collection-jvm-1.4.0.jar" "androidx/versionedparcelable/versionedparcelable/1.1.1/versionedparcelable-1.1.1.aar" "androidx/customview/customview/1.1.0/customview-1.1.0.aar" "androidx/loader/loader/1.1.0/loader-1.1.0.aar" "androidx/cursoradapter/cursoradapter/1.0.0/cursoradapter-1.0.0.aar" "androidx/drawerlayout/drawerlayout/1.1.1/drawerlayout-1.1.1.aar" "androidx/viewpager/viewpager/1.0.0/viewpager-1.0.0.aar" "androidx/arch/core/core-common/2.2.0/core-common-2.2.0.jar" "androidx/arch/core/core-runtime/2.2.0/core-runtime-2.2.0.aar" "androidx/concurrent/concurrent-futures/1.1.0/concurrent-futures-1.1.0.jar" "androidx/lifecycle/lifecycle-livedata-core/2.7.0/lifecycle-livedata-core-2.7.0.aar" "androidx/lifecycle/lifecycle-process/2.7.0/lifecycle-process-2.7.0.aar" "androidx/fragment/fragment/1.6.2/fragment-1.6.2.aar" "androidx/interpolator/interpolator/1.0.0/interpolator-1.0.0.aar" "androidx/tracing/tracing/1.2.0/tracing-1.2.0.aar" "androidx/window/window/1.2.0/window-1.2.0.aar" "androidx/window/window-java/1.2.0/window-java-1.2.0.aar" "androidx/core/core-ktx/1.12.0/core-ktx-1.12.0.aar" "androidx/startup/startup-runtime/1.1.1/startup-runtime-1.1.1.aar" "androidx/emoji2/emoji2/1.3.0/emoji2-1.3.0.aar" "androidx/emoji2/emoji2-views-helper/1.3.0/emoji2-views-helper-1.3.0.aar" "androidx/profileinstaller/profileinstaller/1.3.1/profileinstaller-1.3.1.aar" "androidx/vectordrawable/vectordrawable/1.1.0/vectordrawable-1.1.0.aar" "androidx/vectordrawable/vectordrawable-animated/1.1.0/vectordrawable-animated-1.1.0.aar" "androidx/annotation/annotation-experimental/1.3.1/annotation-experimental-1.3.1.aar" "androidx/collection/collection-ktx/1.4.0/collection-ktx-1.4.0.jar" "androidx/lifecycle/lifecycle-runtime-ktx/2.7.0/lifecycle-runtime-ktx-2.7.0.aar" "androidx/lifecycle/lifecycle-viewmodel-ktx/2.7.0/lifecycle-viewmodel-ktx-2.7.0.aar" "androidx/activity/activity-ktx/1.8.2/activity-ktx-1.8.2.aar" "androidx/savedstate/savedstate-ktx/1.2.1/savedstate-ktx-1.2.1.aar" "androidx/customview/customview-poolingcontainer/1.0.0/customview-poolingcontainer-1.0.0.aar" "androidx/core/core-viewtree/1.0.0/core-viewtree-1.0.0.aar"; do
  f="build/manual-apk/androidx/$(basename $a)"
  [ -s "$f" ] || curl -sfL -o "$f" "https://dl.google.com/dl/android/maven2/$a"
done
[ -s build/manual-apk/androidx/kotlinx-coroutines-android-1.6.4.jar ] || curl -sfL -o build/manual-apk/androidx/kotlinx-coroutines-android-1.6.4.jar "https://repo1.maven.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-android/1.6.4/kotlinx-coroutines-android-1.6.4.jar"
[ -s build/manual-apk/androidx/listenablefuture-1.0.jar ] || curl -sfL -o build/manual-apk/androidx/listenablefuture-1.0.jar "https://repo1.maven.org/maven2/com/google/guava/listenablefuture/1.0/listenablefuture-1.0.jar"
rm -rf build/manual-apk/classes build/manual-apk/gen build/manual-apk/dex build/manual-apk/stage build/manual-apk/flutter-classes build/manual-apk/androidx-classes
mkdir -p build/manual-apk/classes build/manual-apk/gen build/manual-apk/dex build/manual-apk/androidx-classes dist
for aar in build/manual-apk/androidx/*.aar; do
  n=$(basename "$aar" .aar); mkdir -p "build/manual-apk/androidx-classes/$n"
  unzip -oq "$aar" classes.jar -d "build/manual-apk/androidx-classes/$n" || true
done
ANDROIDX_CP=$(ls build/manual-apk/androidx/*.jar build/manual-apk/androidx-classes/*/classes.jar | tr '\n' ':' | sed 's/:$//')
"$BT/aapt2" compile --dir android/app/src/main/res -o build/manual-apk/res.zip
# compile AndroidX AAR resources + generate their R classes (missing R = startup crash)
EXTRA_PKGS=""; AAR_RES=""
for aar in build/manual-apk/androidx/*.aar; do
  n=$(basename "$aar" .aar); d="build/manual-apk/aar-res/$n"; rm -rf "$d"; mkdir -p "$d"
  unzip -oq "$aar" 'res/*' AndroidManifest.xml -d "$d" 2>/dev/null || true
  pkg=$(grep -o 'package="[^"]*"' "$d/AndroidManifest.xml" 2>/dev/null | head -1 | cut -d'"' -f2)
  if [ -d "$d/res" ] && [ -n "$(find "$d/res" -type f | head -1)" ]; then
    "$BT/aapt2" compile --dir "$d/res" -o "build/manual-apk/aar-res/$n.zip" && AAR_RES="$AAR_RES build/manual-apk/aar-res/$n.zip"
    [ -n "$pkg" ] && EXTRA_PKGS="$EXTRA_PKGS:$pkg"
  fi
done
EXTRA_PKGS=$(echo "$EXTRA_PKGS" | sed 's/^://')
"$BT/aapt2" link -o build/manual-apk/app-unsigned.apk -I "$JAR" \
  --manifest android/app/src/main/AndroidManifest.xml \
  --java build/manual-apk/gen --extra-packages "$EXTRA_PKGS" --min-sdk-version 26 --target-sdk-version 34 \
  --version-code "$VCODE" --version-name "$VERSION" build/manual-apk/res.zip $AAR_RES
"$JDK/bin/javac" -cp "$JAR:$ENGINE/android-arm64-release/flutter.jar:$ANDROIDX_CP" -d build/manual-apk/classes $(find build/manual-apk/gen -name '*.java') android/app/src/main/java/io/flutter/plugins/GeneratedPluginRegistrant.java
java -cp "$GRADLE_LIB/kotlin-compiler-embeddable-2.0.20.jar:$GRADLE_LIB/kotlin-stdlib-2.0.20.jar:$GRADLE_LIB/annotations-24.0.1.jar:$GRADLE_LIB/kotlinx-coroutines-core-jvm-1.6.4.jar:$GRADLE_LIB/trove4j-1.0.20200330.jar" \
  org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -classpath "$JAR:build/manual-apk/classes:$ENGINE/android-arm64-release/flutter.jar:$GRADLE_LIB/kotlin-stdlib-2.0.20.jar:$ANDROIDX_CP" \
  -jvm-target 1.8 -no-stdlib -no-reflect \
  -d build/manual-apk/classes $(find android/app/src/main/kotlin -name '*.kt') 2>&1 | grep -v '^warning:' || true
test -f build/manual-apk/classes/com/radarmmitra/radarmmitra/MainActivity.class
# extract flutter.jar classes
mkdir -p build/manual-apk/flutter-classes
cd build/manual-apk/flutter-classes && unzip -oq "$ENGINE/android-arm64-release/flutter.jar" 'io/*' && cd ../../..
"$BT/d8" --lib "$JAR" --min-api 26 --output build/manual-apk/dex \
  $(find build/manual-apk/classes build/manual-apk/flutter-classes -name '*.class') \
  build/manual-apk/androidx/*.jar build/manual-apk/androidx-classes/*/classes.jar \
  "$GRADLE_LIB/kotlin-stdlib-2.0.20.jar"
cd build/manual-apk
for d in dex/classes*.dex; do cp "$d" "$(basename $d)"; zip -q app-unsigned.apk "$(basename $d)"; rm "$(basename $d)"; done
cd ../..
# native libs + assets (stored, page-aligned by zipalign -p)
mkdir -p build/manual-apk/stage/lib/arm64-v8a build/manual-apk/stage/lib/armeabi-v7a build/manual-apk/stage/lib/x86_64 build/manual-apk/stage/assets
cp build/manual/arm64-v8a/app.so build/manual-apk/stage/lib/arm64-v8a/libapp.so
cp build/manual-android-arm/armeabi-v7a/app.so build/manual-apk/stage/lib/armeabi-v7a/libapp.so
cp build/manual-android-x64/x86_64/app.so build/manual-apk/stage/lib/x86_64/libapp.so
for pair in "android-arm64-release arm64-v8a" "android-arm-release armeabi-v7a" "android-x64-release x86_64"; do
  set -- $pair
  unzip -oq "$ENGINE/$1/flutter.jar" "lib/$2/libflutter.so" -d build/manual-apk/stage
done
cp -r build/manual/flutter_assets build/manual-apk/stage/assets/
cd build/manual-apk/stage && zip -qr0 ../app-unsigned.apk lib assets && cd ../../..
"$BT/zipalign" -f -p 4 build/manual-apk/app-unsigned.apk build/manual-apk/app-aligned.apk
# signing from android/key.properties (gitignored)
PASS=$(grep storePassword android/key.properties | cut -d= -f2)
"$BT/apksigner" sign --min-sdk-version 26 --v1-signing-enabled true --v2-signing-enabled true \
  --v3-signing-enabled true --ks android/radarmmitra.keystore --ks-pass "pass:$PASS" \
  --key-pass "pass:$PASS" --out "dist/RadarMitra-v$VERSION.apk" build/manual-apk/app-aligned.apk
"$BT/apksigner" verify "dist/RadarMitra-v$VERSION.apk"
ls -lh "dist/RadarMitra-v$VERSION.apk"
sha256sum "dist/RadarMitra-v$VERSION.apk"
