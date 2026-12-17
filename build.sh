#!/usr/bin/env bash
# 纯命令行打包（不依赖 Gradle/Android Studio）
set -e
SDK=/home/user/android-sdk
BT=$SDK/build-tools/34.0.0
[ -d "$BT" ] || BT=$(ls -d $SDK/build-tools/* | tail -1)
AJAR=$SDK/platforms/android-34/android.jar
PROJ=$(cd "$(dirname "$0")" && pwd)
OUT=$PROJ/build
rm -rf "$OUT"
mkdir -p "$OUT/compiled" "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "== 1/6 aapt2 compile =="
"$BT/aapt2" compile --dir "$PROJ/app/src/main/res" -o "$OUT/compiled/res.zip"

echo "== 2/6 aapt2 link =="
"$BT/aapt2" link \
  -o "$OUT/base.apk" \
  -I "$AJAR" \
  --manifest "$PROJ/app/src/main/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 24 \
  --target-sdk-version 34 \
  --version-code 950 \
  --version-name 9.5.0 \
  "$OUT/compiled/res.zip"

echo "== 3/6 javac =="
JAVAC=javac
[ -x /home/user/android-dev/jdk17/bin/javac ] && JAVAC=/home/user/android-dev/jdk17/bin/javac
find "$PROJ/app/src/main/java" "$OUT/gen" -name "*.java" > "$OUT/sources.txt"
if ! "$JAVAC" -encoding UTF-8 -source 8 -target 8 -nowarn \
  -cp "$AJAR:$PROJ/app/libs/shizuku-api.jar:$PROJ/app/libs/shizuku-provider.jar:$PROJ/app/libs/shizuku-aidl.jar:$PROJ/app/libs/shizuku-shared.jar" -d "$OUT/classes" @"$OUT/sources.txt" > "$OUT/javac.log" 2>&1; then
  grep -v "bootstrap class path" "$OUT/javac.log" >&2
  echo "javac 编译失败，已中止" >&2
  exit 1
fi

echo "== 4/6 d8 =="
find "$OUT/classes" -name "*.class" > "$OUT/classes.txt"
"$BT/d8" --lib "$AJAR" --min-api 24 --output "$OUT/dex" @"$OUT/classes.txt" "$PROJ/app/libs/shizuku-api.jar" "$PROJ/app/libs/shizuku-provider.jar" "$PROJ/app/libs/shizuku-aidl.jar" "$PROJ/app/libs/shizuku-shared.jar"

echo "== 5/6 打包 + 对齐 =="
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q "$OUT/unsigned.apk" classes.dex)
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "== 6/6 签名 =="
KS=$PROJ/debug.keystore
if [ ! -f "$KS" ]; then
  keytool -genkeypair -v -keystore "$KS" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$PROJ/TapA11y-debug.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --print-certs "$PROJ/TapA11y-debug.apk" | head -3

echo "== 完成 =="
ls -lh "$PROJ/TapA11y-debug.apk"
