#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if [[ -x /usr/libexec/java_home ]]; then export JAVA_HOME="$(/usr/libexec/java_home -v 17)"; fi
export PATH="${JAVA_HOME:?Set JAVA_HOME to JDK 17}/bin:$PATH"
mkdir -p build/check
python3 tests/test_catalogue.py
python3 tools/compile_remotes.py build/check/BundledRemotes.java --tests
javac --release 8 -encoding UTF-8 -d build/check \
   build/check/{BundledRemotes,FixtureRemotes}.java \
   src/main/java/home/tvprobe/{VoiceButton,RemoteKeyGate,RemoteProfile,RemoteVoiceKey,RoutePolicy}.java \
   tests/{VoiceButtonTest,RemoteKeyGateTest,RoutePolicyTest,SonyCompatibilityTest,RemoteProfileTest}.java
for name in VoiceButtonTest RemoteKeyGateTest RoutePolicyTest SonyCompatibilityTest RemoteProfileTest; do
    java -ea -cp build/check "home.tvprobe.$name"
done
