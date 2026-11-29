#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd -P)
cd "$ROOT"
TEST_DIR=$(mktemp -d "${TMPDIR:-/tmp}/wifi-proxy-test.XXXXXX")
trap 'rm -rf "$TEST_DIR"' EXIT HUP INT TERM
javac --release 17 -encoding UTF-8 -nowarn -d "$TEST_DIR" \
    src/com/eta/wifiproxy/ProxyConfig.java \
    src/com/eta/wifiproxy/ProxyState.java \
    src/com/eta/wifiproxy/WifiProxySpec.java \
    src/com/eta/wifiproxy/WifiScopePlan.java \
    src/com/eta/wifiproxy/RootCommandRunner.java \
    src/com/eta/wifiproxy/ProxyRepository.java \
    tests/host/android/content/SharedPreferences.java \
    tests/SnapshotReadTest.java \
    tests/WifiScopeTest.java \
    tests/ProxyCoreTest.java
java -cp "$TEST_DIR" com.eta.wifiproxy.ProxyCoreTest
java -cp "$TEST_DIR" com.eta.wifiproxy.WifiScopeTest
java -cp "$TEST_DIR" com.eta.wifiproxy.SnapshotReadTest "$TEST_DIR"
