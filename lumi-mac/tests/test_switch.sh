#!/bin/bash
# Verify both choices and rollback with a local fake ADB, without touching a device.
set -euo pipefail
cd "$(dirname "$0")/.."
export MOCK_DIR="$PWD/build/fake-adb"
mkdir -p "$MOCK_DIR/mac"
export ADB="$MOCK_DIR/adb"
export TV_ENDPOINT="127.0.0.1:1"
cp '切换电视助手.command' "$MOCK_DIR/test.sh"
cp mac/connect.sh "$MOCK_DIR/mac/connect.sh"
cat > "$ADB" <<'STUB'
#!/bin/bash
set -eu
case "$*" in
    *'connect '*) exit 0;;
    *'getprop ro.product.model') echo 'BRAVIA 4K AE2';;
    *'pm path '*) echo 'package:fake.apk';;
    *'cmd role get-role-holders'*) cat "$MOCK_DIR/current";;
    *'cmd role add-role-holder'*) echo "${!#}" > "$MOCK_DIR/current";;
    *'settings get secure voice_interaction_service')
        if [[ "${FAIL_CHANGE:-0}" == 1 ]]; then echo 'different/service'
        else echo "$(cat "$MOCK_DIR/current")/service"; fi;;
    *) exit 1;;
esac
STUB
chmod +x "$ADB"
echo com.sony.dtv.searchapp > "$MOCK_DIR/current"
bash "$MOCK_DIR/test.sh" --check
echo 1 | bash "$MOCK_DIR/test.sh"
[[ "$(cat "$MOCK_DIR/current")" == home.tvvoice ]]
echo 2 | bash "$MOCK_DIR/test.sh"
[[ "$(cat "$MOCK_DIR/current")" == com.sony.dtv.searchapp ]]
if echo 1 | FAIL_CHANGE=1 bash "$MOCK_DIR/test.sh"; then exit 1; fi
[[ "$(cat "$MOCK_DIR/current")" == com.sony.dtv.searchapp ]]
echo "助手选择与回退测试通过"
for bad in 'not-an-endpoint' 'localhost:1' '192.0.2.256:42' '192.0.2.1:99999'; do
    if TV_ENDPOINT="$bad" bash "$MOCK_DIR/test.sh" --check; then exit 1; fi
done
echo "无效连接地址已拒绝"
