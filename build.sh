#!/bin/bash
# AstroMili (com.alfredo.astromili): aapt2 + javac + d8 + zipalign + apksigner, sin Gradle.
set -euo pipefail
cd "$(dirname "$0")"
VER=${VER:-1.0.0}; CODE=${CODE:-1}
TC=/workspace/panel-cel/toolchain
export JAVA_HOME=$TC/jdk-17.0.20.1+1; export PATH=$JAVA_HOME/bin:$PATH
BT=$TC/sdk/build-tools/36.0.0; AJ=$TC/sdk/platforms/android-36/android.jar
OUT=apk-out
rm -rf "$OUT"; mkdir -p "$OUT/cls" "$OUT/compiled" "$OUT/gen" "$OUT/dex"
LIBS="third_party/tfl/classes.jar:third_party/tfapi/classes.jar"

"$BT/aapt2" compile --dir res -o "$OUT/compiled"
"$BT/aapt2" link -I "$AJ" --manifest AndroidManifest.xml --min-sdk-version 24 --target-sdk-version 34 \
  --version-code "$CODE" --version-name "$VER" --java "$OUT/gen" -A assets -0 tflite \
  -o "$OUT/base.apk" "$OUT/compiled"/*.flat

javac -encoding UTF-8 --release 8 -Xlint:-options -Xlint:-deprecation -cp "$AJ:$LIBS" -d "$OUT/cls" \
  $(find src "$OUT/gen" -name '*.java')

"$BT/d8" --release --min-api 24 --lib "$AJ" --output "$OUT/dex" \
  $(find "$OUT/cls" -name '*.class') third_party/tfl/classes.jar third_party/tfapi/classes.jar

cp "$OUT/base.apk" "$OUT/unsigned.apk"
python3 - <<PY
import zipfile
z=zipfile.ZipFile('$OUT/unsigned.apk','a',zipfile.ZIP_DEFLATED)
import glob,os
for f in sorted(glob.glob('$OUT/dex/*.dex')): z.write(f, os.path.basename(f))
for abi in ['arm64-v8a','armeabi-v7a','x86_64']:
    z.write('third_party/tfl/jni/%s/libtensorflowlite_jni.so'%abi, 'lib/%s/libtensorflowlite_jni.so'%abi)
z.close()
PY
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
APK="AstroMili-$VER.apk"
"$BT/apksigner" sign --min-sdk-version 24 --ks "$HOME/.keystores/alfredo-release.jks" --ks-key-alias alfredo \
  --ks-pass "file:$HOME/.keystores/alfredo-release.pass" --out "$APK" "$OUT/aligned.apk"
rm -f "$APK.idsig"
"$BT/apksigner" verify "$APK" && echo "firma OK"
"$BT/aapt2" dump badging "$APK" | grep -E "package:|sdkVersion|targetSdk|application-label|native-code"
ls -la "$APK"; echo "BUILD_OK $APK"
