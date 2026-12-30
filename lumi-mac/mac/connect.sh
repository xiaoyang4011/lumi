# Sourced by interactive commands. Never select an arbitrary paired TV.
export PATH="$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"
export ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
port=5048
if [[ ! -x "$ADB" ]]; then
    echo "需要 Android SDK Platform-Tools。"
    exit 1
fi
mkdir -p build
adbvoice() { "$ADB" -P "$port" "$@" </dev/null; }
endpoint="${TV_ENDPOINT:-}"
if [[ -z "$endpoint" && -n "${TV_HOST:-}" ]]; then
    endpoint="$(adbvoice mdns services | awk -v host="$TV_HOST" '
        index($2,"_adb-tls-connect._tcp")==1 && index($3,host":")==1 {print $3; exit}')"
fi
if [[ -z "$endpoint" ]]; then
    read -r -p "输入电视无线调试主页的 IPv4 地址:连接端口（不要填配对码） " endpoint
fi
if ! [[ "$endpoint" =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}:([1-9][0-9]{0,4})$ ]] ||
   (( ${endpoint##*:} > 65535 )); then
    echo "请检查地址和连接端口。"
    exit 1
fi
IFS=. read -r a b c d <<<"${endpoint%:*}"
for octet in "$a" "$b" "$c" "$d"; do
    if (( 10#$octet > 255 )); then echo "IPv4 地址无效。"; exit 1; fi
done
adbvoice connect "$endpoint"
tv_shell() { adbvoice -s "$endpoint" shell "$@"; }
if [[ "$(tv_shell getprop ro.product.model | tr -d '\r')" != 'BRAVIA 4K AE2' ]]; then
    echo "请确认已配对，且连接的是受支持的 BRAVIA 7。"
    exit 1
fi
