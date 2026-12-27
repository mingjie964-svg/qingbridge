#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"
: "${SDK:=$PWD/../sdk}"
: "${PLATFORM:=$SDK/android-35/android.jar}"
: "${BT:=$SDK/android-15}"
: "${ZXING:=$SDK/core-3.5.3.jar}"
: "${OUT:=$PWD/../work/app}"
: "${KEYSTORE:=$PWD/../work/local.p12}"
mkdir -p "$OUT"
out=$(mktemp -d "$OUT/stage.XXXXXXXX")
mkdir -p "$out/classes" "$out/gen" "$out/dex"
"$BT/aapt2" compile --dir res/ -o "$out/res.zip"
"$BT/aapt2" link -I "$PLATFORM" --manifest AndroidManifest.xml -A assets --java "$out/gen" -o "$out/base.apk" "$out/res.zip"
java com.sun.tools.javac.Main -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$PLATFORM:$BT/core-lambda-stubs.jar" -classpath "$ZXING" -d "$out/classes" $(find java "$out/gen" -name '*.java')
(cd "$out/classes" && zip -qr "$out/code.jar" .)
"$BT/d8" --release --min-api 29 --lib "$PLATFORM" --output "$out/dex" "$out/code.jar" "$ZXING"
(cd "$out/dex" && zip -q "$out/base.apk" classes*.dex)
"$BT/zipalign" -p -f 4 "$out/base.apk" "$out/aligned.apk"
if [[ -z "${QING_PASS:-}" ]]; then
  echo "请用环境变量 QING_PASS 设置你自己的本机签名密码。" >&2; exit 2
fi
if [[ ! -e "$KEYSTORE" ]]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storetype PKCS12 -storepass:env QING_PASS -alias qing -keyalg RSA -keysize 3072 -validity 3650 -dname "CN=QingBridge Personal Local Build"
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass env:QING_PASS --ks-key-alias qing --out "$OUT/QingBridge.apk" "$out/aligned.apk"
"$BT/apksigner" verify --verbose --print-certs "$OUT/QingBridge.apk"
"$BT/zipalign" -c -p 4 "$OUT/QingBridge.apk"
