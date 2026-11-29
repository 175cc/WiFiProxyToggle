#!/bin/sh
# Local-only build. No SDK downloads and no default signing identity.
set +x
set +a
set -eu

usage() { printf '%s\n' 'Usage: sh build.sh [--unsigned]'; }
mode=signed
case $# in
    0) ;;
    1) case $1 in
           --unsigned) mode=unsigned ;;
           -h|--help) usage; exit 0 ;;
           *) usage >&2; exit 2 ;;
       esac ;;
    *) usage >&2; exit 2 ;;
esac

# Clear the exported signing settings before invoking any external tools.
unset _wpt_file _wpt_alias _wpt_store _wpt_key
_wpt_file=${WPT_KEYSTORE-}
_wpt_alias=${WPT_KEY_ALIAS-}
_wpt_store=${WPT_STORE_PASSWORD-}
_wpt_key=${WPT_KEY_PASSWORD-}
unset WPT_KEYSTORE WPT_KEY_ALIAS WPT_STORE_PASSWORD WPT_KEY_PASSWORD

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd -P)
cd "$ROOT"
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
bt=${ANDROID_BUILD_TOOLS_DIR:-${sdk:+$sdk/build-tools/${ANDROID_BUILD_TOOLS_VERSION:-35.0.0}}}
android_jar=${ANDROID_JAR:-${sdk:+$sdk/platforms/android-35/android.jar}}
r8_jar=${R8_JAR:-${bt:+$bt/lib/d8.jar}}
apksig_jar=${APKSIG_JAR:-${bt:+$bt/lib/apksigner.jar}}

need_file() {
    if [ ! -f "$1" ] || [ ! -r "$1" ]; then
        printf 'Missing or unreadable %s. See README.md.\n' "$2" >&2
        exit 2
    fi
}
for tool in javac java python3; do
    command -v "$tool" >/dev/null 2>&1 || { printf 'Missing command: %s\n' "$tool" >&2; exit 2; }
done
need_file "$android_jar" ANDROID_JAR
need_file "$r8_jar" R8_JAR
if [ "$mode" = signed ]; then
    need_file "$apksig_jar" APKSIG_JAR
    need_file "$_wpt_file" WPT_KEYSTORE
    [ -n "$_wpt_alias" ] || { echo 'Set WPT_KEY_ALIAS.' >&2; exit 2; }
    [ -n "$_wpt_store" ] || { echo 'Set WPT_STORE_PASSWORD.' >&2; exit 2; }
fi

out=${WPT_OUTPUT_DIR:-$ROOT/build}
mkdir -p -- "$out"
out=$(CDPATH= cd -- "$out" && pwd -P)
stage=$(mktemp -d "$out/.stage.XXXXXX")
trap 'rm -rf -- "$stage"' 0
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

mkdir -p "$stage/classes" "$stage/dex"
javac --release 17 -encoding UTF-8 -nowarn -cp "$android_jar" -d "$stage/classes" \
    src/com/eta/wifiproxy/*.java
TMPDIR="$stage" sh tools/test.sh
java -Xmx1g -cp "$r8_jar" com.android.tools.r8.D8 --release --min-api 33 \
    --lib "$android_jar" --output "$stage/dex" "$stage"/classes/com/eta/wifiproxy/*.class
WIFI_PROXY_BUILD_DIR="$stage" python3 gen_icon_arsc.py "$stage/resources.arsc"
WIFI_PROXY_BUILD_DIR="$stage" python3 gen_apk.py "$stage/unsigned.apk"

artifact="$stage/unsigned.apk"
name=WifiProxyToggle-unsigned.apk
if [ "$mode" = signed ]; then
    mkdir -p "$stage/signer"
    javac --release 17 -encoding UTF-8 -cp "$apksig_jar" -d "$stage/signer" tools/Sign.java
    WPT_KEYSTORE="$_wpt_file" WPT_KEY_ALIAS="$_wpt_alias" WPT_STORE_PASSWORD="$_wpt_store" \
        WPT_KEY_PASSWORD="$_wpt_key" java -cp "$apksig_jar:$stage/signer" Sign "$artifact" "$stage/signed.apk"
    artifact="$stage/signed.apk"
    name=WifiProxyToggle.apk
fi
python3 tools/verify_apk.py "$artifact"
mv -f -- "$artifact" "$out/$name"
printf 'Built: %s/%s\n' "$out" "$name"
