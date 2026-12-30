#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
if [[ -x /usr/libexec/java_home ]]; then export JAVA_HOME="$(/usr/libexec/java_home -v 17)"; fi
export PATH="${JAVA_HOME:?Set JAVA_HOME to JDK 17}/bin:$PATH"
bt="$sdk/build-tools/${BUILD_TOOLS:-36.0.0}"
android="$sdk/platforms/android-34/android.jar"
out="${LUMI_TV_OUT:-$PWD/dist}"
mkdir -p build/lib "$out"
libs=()
while read -r hash coord; do
    dep="build/lib/${coord##*/}.jar"
    if [[ ! -f "$dep" ]]; then
        curl --proto '=https' -fsS --retry 2 -o "$dep.tmp" "https://repo.maven.apache.org/maven2/$coord.jar"
        mv "$dep.tmp" "$dep"
    fi
    echo "$hash  $dep" | shasum -a 256 -c -
    libs+=("$dep")
done < dependencies.lock
classpath="$(IFS=:; echo "${libs[*]}")"
work="$(mktemp -d "$PWD/build/apk.XXXXXX")"
mkdir -p "$work/classes" "$work/dex"
python3 tools/compile_remotes.py "$work/BundledRemotes.java"
apk="$out/Lumi-TV-1.0.0.apk"
# Existing deployments must use the original key. Never create a replacement
# at a user-specified keystore path or embed a signing password in the script.
key="${LUMI_TV_KEYSTORE:-}"
password_file="${LUMI_TV_PASSWORD_FILE:-}"
if [[ -z "$key" ]]; then
    if [[ -n "$password_file" ]]; then
        echo "请同时设置 LUMI_TV_KEYSTORE 和 LUMI_TV_PASSWORD_FILE。"
        exit 1
    fi
    key_dir="${LUMI_TV_KEY_DIR:-$HOME/.local/share/lumi-tv}"
    key="$key_dir/development.p12"
    password_file="$key_dir/development.pass"
    if [[ ! -e "$key" && ! -e "$password_file" ]]; then
        (umask 077
         mkdir -p "$key_dir"
         set -C
         openssl rand -hex 32 > "$password_file"
         keytool -genkeypair -keystore "$key" -storetype PKCS12 -storepass:file "$password_file" \
             -alias tvvoice -keyalg RSA -keysize 2048 -validity 7300 -dname "CN=Lumi Development")
    fi
fi
if [[ ! -r "$key" || ( -n "$password_file" && ! -r "$password_file" ) ]]; then
    echo "请检查原签名文件和密码文件。未创建替代密钥。"
    exit 1
fi
sign_args=(--ks "$key" --ks-key-alias "${LUMI_TV_KEY_ALIAS:-tvvoice}")
if [[ -n "$password_file" ]]; then sign_args+=(--ks-pass "file:$password_file"); fi
"$bt/aapt2" compile --dir src/main/res -o "$work/res.zip"
"$bt/aapt2" link -I "$android" --manifest src/main/AndroidManifest.xml --java "$work/gen" \
    -o "$work/app.apk" "$work/res.zip"
javac -encoding UTF-8 --release 8 -classpath "$android:$classpath" -d "$work/classes" \
    "$work/gen/home/tvvoice/R.java" "$work/BundledRemotes.java" src/main/java/home/tvprobe/*.java
jar cf "$work/code.jar" -C "$work/classes" .
"$bt/d8" --min-api 31 --lib "$android" --output "$work/dex" "$work/code.jar" "${libs[@]}"
(cd "$work/dex" && zip -q -0 "$work/app.apk" classes.dex)
"$bt/zipalign" -p 4 "$work/app.apk" "$work/align.apk"
"$bt/apksigner" sign "${sign_args[@]}" --v4-signing-enabled false --out "$work/signed.apk" "$work/align.apk"
"$bt/apksigner" verify --verbose "$work/signed.apk"
"$bt/zipalign" -c 4 "$work/signed.apk"
cp "$work/signed.apk" "$apk"
(cd "$out" && shasum -a 256 "$(basename "$apk")" > "$(basename "$apk").sha256")
echo "$apk"
