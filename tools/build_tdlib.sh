#!/bin/bash
# Build TDLib (official tdlib/td) Java interface for arm64-v8a only.
# Adapted from td/example/android/{build-openssl,build-tdlib}.sh,
# skipping php AddIntDef/javadoc steps (annotations not required to compile).
set -e
TC=$HOME/workspace/android-toolchain
export JAVA_HOME=$TC/jdk
export ANDROID_HOME=$TC/android-sdk
NDK=$ANDROID_HOME/ndk/26.2.11394342
export PATH=$JAVA_HOME/bin:$TC/gperf-install/bin:$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH
ABI=arm64-v8a
API=24
cd $TC/td/example/android

# ---- OpenSSL 1.1.1w static, arm64 ----
if [ ! -f third-party/openssl/$ABI/lib/libcrypto.a ]; then
  echo "=== building OpenSSL ==="
  cd $TC
  [ -s openssl.tar.gz ] || wget -q https://github.com/openssl/openssl/archive/refs/tags/OpenSSL_1_1_1w.tar.gz -O openssl.tar.gz
  rm -rf openssl-OpenSSL_1_1_1w
  tar xzf openssl.tar.gz
  cd openssl-OpenSSL_1_1_1w
  export ANDROID_NDK_ROOT=$NDK
  export ANDROID_NDK_HOME=$NDK
  LDFLAGS=-Wl,-z,max-page-size=16384 ./Configure android-arm64 no-shared -U__ANDROID_API__ -D__ANDROID_API__=$API
  sed -i.bak 's/-O3/-O3 -ffunction-sections -fdata-sections/g' Makefile
  make depend -s
  make -j4 -s
  mkdir -p $TC/td/example/android/third-party/openssl/$ABI/lib
  cp libcrypto.a libssl.a $TC/td/example/android/third-party/openssl/$ABI/lib/
  cp -r include $TC/td/example/android/third-party/openssl/$ABI/
  cd $TC/td/example/android
  echo "=== OpenSSL done ==="
fi

# ---- generate sources + Java API ----
echo "=== generating TDLib sources ==="
mkdir -p build-native-Java
cd build-native-Java
cmake -DTD_GENERATE_SOURCE_FILES=ON ..
cmake --build . -j4
cd ..
cmake --build build-native-Java --target tl_generate_java
mkdir -p tdlib/java/org/drinkless/tdlib tdlib/libs/$ABI
cp -p ../java/org/drinkless/tdlib/Client.java tdlib/java/org/drinkless/tdlib/
mv org/drinkless/tdlib/TdApi.java tdlib/java/org/drinkless/tdlib/
rm -rf org
echo "=== Java API generated ==="
ls -lh tdlib/java/org/drinkless/tdlib/

# ---- build tdjni arm64 ----
echo "=== building tdjni $ABI ==="
mkdir -p build-$API-$ABI-Java
cd build-$API-$ABI-Java
cmake -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DOPENSSL_ROOT_DIR="$TC/td/example/android/third-party/openssl/$ABI" \
  -DCMAKE_BUILD_TYPE=Release \
  -DANDROID_ABI="$ABI" -DANDROID_STL=c++_static \
  -DANDROID_PLATFORM="android-$API" \
  -DTD_ENABLE_PCH:BOOL=ON \
  -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
  ..
# ninja may not exist; fall back handled by caller if configure fails
cmake --build . --target tdjni -j4
cp -p libtdjni.so ../tdlib/libs/$ABI/libtdjni.so.debug
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-debug --strip-unneeded \
  ../tdlib/libs/$ABI/libtdjni.so.debug -o ../tdlib/libs/$ABI/libtdjni.so
cd ..
ls -lh tdlib/libs/$ABI/
echo "TDLIB_BUILD_DONE"
