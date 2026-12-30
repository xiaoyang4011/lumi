#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if [[ -x /usr/libexec/java_home ]]; then export JAVA_HOME="$(/usr/libexec/java_home -v 17)"; fi
export PATH="${JAVA_HOME:?Set JAVA_HOME to JDK 17}/bin:$PATH"
mkdir -p build/check
javac --release 8 -encoding UTF-8 -d build/check \
   src/main/java/home/tvprobe/{VoiceButton,RemoteKeyGate,RoutePolicy}.java \
   tests/{VoiceButtonTest,RemoteKeyGateTest,RoutePolicyTest,SonyCompatibilityTest}.java
for name in VoiceButtonTest RemoteKeyGateTest RoutePolicyTest SonyCompatibilityTest; do
    java -ea -cp build/check "home.tvprobe.$name"
done
