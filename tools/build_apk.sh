#!/bin/bash
# 手动打包（不用 Gradle daemon）：aapt2 + kotlinc/javac + d8 + zipalign + apksigner
# 前置：JDK17、Android SDK platform-34/build-tools 34、kotlin-compiler 1.9.24
# 环境变量：JAVA_HOME, ANDROID_HOME, KOTLINC_HOME
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
TC=${TOOLCHAIN:-$HOME/workspace/android-toolchain}
export JAVA_HOME=${JAVA_HOME:-$TC/jdk}
export ANDROID_HOME=${ANDROID_HOME:-$TC/android-sdk}
export PATH=$JAVA_HOME/bin:$PATH
KOTLINC=${KOTLINC_HOME:-$TC/kotlinc}/bin/kotlinc
BT=$ANDROID_HOME/build-tools/34.0.0
ANDROID_JAR=$ANDROID_HOME/platforms/android-34/android.jar
VERSION_CODE=15
VERSION_NAME=2.2.6
OUT=$ROOT/build-manual
rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/apk/lib/arm64-v8a" "$OUT/apk/assets"

# manifest 注入 package/版本/sdk（源码 manifest 保持 AGP 风格）
python3 - "$ROOT" "$OUT" "$VERSION_CODE" "$VERSION_NAME" <<'PY'
import sys
root, out, vc, vn = sys.argv[1:5]
s = open(f"{root}/app/src/main/AndroidManifest.xml").read()
s = s.replace('<manifest xmlns:android="http://schemas.android.com/apk/res/android">',
 f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.xiaolu.netdisk"
    android:versionCode="{vc}"
    android:versionName="{vn}">
    <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="34" />''')
open(f"{out}/AndroidManifest.xml", "w").write(s)
PY

echo "== deps (Material Components AARs) =="
if [ ! -f "$ROOT/tools/deps/deps.txt" ]; then
  python3 "$ROOT/tools/fetch_deps.py"
fi
mkdir -p "$OUT/deps" "$OUT/dep-res"
DEP_JARS=""
EXTRA_PACKAGES=""
for aar in "$ROOT"/tools/deps/*.aar; do
  name=$(basename "$aar" .aar)
  mkdir -p "$OUT/deps/$name"
  unzip -q -o "$aar" -d "$OUT/deps/$name"
  # material 与 appcompat 都有 SearchView styleable，aapt2 合并冲突；不用 material SearchView，剔除其声明
  if [ "$name" = "material-1.12.0" ]; then
    python3 - "$OUT/deps/$name/res/values/values.xml" <<'PYEOF'
import re, sys
p = sys.argv[1]
s = open(p).read()
s = re.sub(r'<declare-styleable name="SearchView">.*?</declare-styleable>', '', s, flags=re.S)
open(p, "w").write(s)
PYEOF
  fi
  pkg=$(python3 -c "import re,sys; print(re.search(r'package=\"([^\"]+)\"', open(sys.argv[1]).read()).group(1))" "$OUT/deps/$name/AndroidManifest.xml")
  EXTRA_PACKAGES="${EXTRA_PACKAGES:+$EXTRA_PACKAGES:}$pkg"
  if [ -d "$OUT/deps/$name/res" ] && [ -n "$(ls -A "$OUT/deps/$name/res")" ]; then
    "$BT/aapt2" compile --dir "$OUT/deps/$name/res" -o "$OUT/dep-res/$name.zip"
  fi
  DEP_JARS="$DEP_JARS $OUT/deps/$name/classes.jar"
  for j in "$OUT/deps/$name"/libs/*.jar; do
    [ -f "$j" ] && DEP_JARS="$DEP_JARS $j"
  done
done
for jar in "$ROOT"/tools/deps/*.jar; do
  DEP_JARS="$DEP_JARS $jar"
done
DEP_CP=$(echo $DEP_JARS | tr ' ' ':')
echo "dep jars: $(echo $DEP_JARS | wc -w), extra packages: $EXTRA_PACKAGES"

echo "== aapt2 compile/link =="
"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$ANDROID_JAR" \
  --manifest "$OUT/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --extra-packages "$EXTRA_PACKAGES" \
  --auto-add-overlay \
  "$OUT/res.zip" "$OUT"/dep-res/*.zip

echo "== BuildConfig =="
mkdir -p "$OUT/gen/com/xiaolu/netdisk"
cat > "$OUT/gen/com/xiaolu/netdisk/BuildConfig.java" <<EOF
package com.xiaolu.netdisk;
public final class BuildConfig {
    public static final boolean DEBUG = true;
    public static final String APPLICATION_ID = "com.xiaolu.netdisk";
    public static final String BUILD_TYPE = "debug";
    public static final int VERSION_CODE = $VERSION_CODE;
    public static final String VERSION_NAME = "$VERSION_NAME";
}
EOF

echo "== kotlinc + javac =="
find "$ROOT/app/src/main/java" "$OUT/gen" -name '*.kt' -o -name '*.java' > "$OUT/sources.txt"
wc -l "$OUT/sources.txt"
JAVA_OPTS=-Xmx2560m "$KOTLINC" -cp "$ANDROID_JAR:$DEP_CP" -d "$OUT/classes" @"$OUT/sources.txt" -jvm-target 17 -nowarn

# kotlinc 只读 Java 源码不生成其 class，必须再用 javac 编译 Java 源（TDLib Client/TdApi、R、BuildConfig），
# 否则 dex 里缺这些类，启动即 NoClassDefFoundError 闪退（v2.0.0/v2.0.1 的 bug）
echo "== javac (Java sources) =="
KOTLIN_STDLIB_EARLY=$(dirname "$KOTLINC")/../lib/kotlin-stdlib.jar
grep '\.java$' "$OUT/sources.txt" > "$OUT/java-sources.txt" || true
wc -l "$OUT/java-sources.txt"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 17 -target 17 \
  -cp "$ANDROID_JAR:$OUT/classes:$KOTLIN_STDLIB_EARLY:$DEP_CP" \
  -d "$OUT/classes" @"$OUT/java-sources.txt"
# 校验关键类必须在
for c in org/drinkless/tdlib/Client.class org/drinkless/tdlib/TdApi.class com/xiaolu/netdisk/BuildConfig.class com/xiaolu/netdisk/R.class; do
  test -f "$OUT/classes/$c" || { echo "MISSING CLASS: $c"; exit 1; }
done
echo "java classes OK: $(find "$OUT/classes/org" -name '*.class' | wc -l) tdlib classes"

echo "== d8 =="
KOTLIN_STDLIB=$(dirname "$KOTLINC")/../lib/kotlin-stdlib.jar
# d8 需要 class 文件列表（目录也可以）
"$BT/d8" --min-api 24 --lib "$ANDROID_JAR" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class') "$KOTLIN_STDLIB" $DEP_JARS
ls -lh "$OUT/dex"

echo "== assemble apk =="
cd "$OUT"
unzip -q -o base.apk -d apk-extract
cp apk-extract/AndroidManifest.xml apk/
cp apk-extract/resources.arsc apk/ 2>/dev/null || true
cp -r apk-extract/res apk/ 2>/dev/null || true
cp dex/*.dex apk/
cp "$ROOT/app/src/main/jniLibs/arm64-v8a/libtdjni.so" apk/lib/arm64-v8a/
cp "$ROOT/app/src/main/assets/index.json" apk/assets/ 2>/dev/null || true
for d in "$OUT"/deps/*/assets; do
  [ -d "$d" ] && cp -r "$d"/. apk/assets/ 2>/dev/null || true
done
cd apk
# resources.arsc 必须不压缩存放（Android 11+ 要求，压缩会报安装失败 -124）
zip -q -0 "$OUT/unsigned.apk" resources.arsc
zip -q -r -9 "$OUT/unsigned.apk" . -x 'lib/*' -x 'resources.arsc'
zip -q -9 "$OUT/unsigned.apk" lib/arm64-v8a/libtdjni.so
cd "$OUT"
"$BT/zipalign" -f -p 4 unsigned.apk aligned.apk

echo "== sign (debug keystore) =="
KEYSTORE=${KEYSTORE:-$TC/debug.keystore}
if [ ! -f "$KEYSTORE" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEYSTORE" -storepass android \
    -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"
fi
mkdir -p "$ROOT/app/build/outputs/apk/debug"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$ROOT/app/build/outputs/apk/debug/app-debug.apk" aligned.apk
"$BT/apksigner" verify --print-certs "$ROOT/app/build/outputs/apk/debug/app-debug.apk" | head -3
ls -lh "$ROOT/app/build/outputs/apk/debug/app-debug.apk"
echo "APK_BUILD_DONE"
