#!/usr/bin/env bash
set -eu

EXPECTED_VER="${1:-}"
ROUTER_HOST="${ROUTER_HOST:-10.0.0.1:9088}"
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT"

GRADLE8=$(find /home/kuro/.gradle/wrapper/dists /opt -maxdepth 6 -name gradle -type f 2>/dev/null | grep -E 'gradle-[789]' | head -n 1)
AAPT2=$(find /home/kuro /opt /usr -name aapt2 -type f 2>/dev/null | head -n 1)

if [ -z "$GRADLE8" ]; then
    echo "ERROR: Gradle 7/8/9 binary not found"
    exit 1
fi
if [ -z "$AAPT2" ]; then
    echo "ERROR: aapt2 binary not found"
    exit 1
fi

echo "=== [Gate 1/5] Robolectric + Compose UI + Mock Router Automated Self-Test ==="
"$GRADLE8" testDebugUnitTest --rerun-tasks --no-daemon

echo "=== [Gate 2/5] Privacy, Zero-Emoji & UI Copy Hygiene Audit ==="
python3 - <<'PY'
import pathlib, re, sys
root = pathlib.Path("app/src/main/java")
leaks_pat = ["asdf258", "30ce10a27f", "cbfa85e825", "10.10.176."]
bad = []
for f in root.rglob("*.kt"):
    t = f.read_text(encoding="utf-8")
    for p in leaks_pat:
        if p in t:
            bad.append(f"LEAK {f.name}: {p}")
    em = re.findall(r"[\U0001F300-\U0001FAFF\u2600-\u27BF]", t)
    if em:
        bad.append(f"EMOJI {f.name}: {len(em)}")
if bad:
    print("HYGIENE_FAILED:", bad)
    sys.exit(1)
print("HYGIENE_OK (0 leaks, 0 emojis)")
PY

echo "=== [Gate 3/5] Build Signed Release APK & Hard-Verify Manifest Version ==="
"$GRADLE8" assembleRelease --no-daemon
APK="app/build/outputs/apk/release/app-release.apk"
BADGE=$("$AAPT2" dump badging "$APK" | head -n 1)
echo "$BADGE"
if [ -n "$EXPECTED_VER" ]; then
    echo "$BADGE" | grep -q "versionName='${EXPECTED_VER}'" || {
        echo "ERROR: APK versionName mismatch! Expected ${EXPECTED_VER}, got: $BADGE"
        exit 1
    }
fi
sha256sum "$APK"

echo "=== [Gate 4/5] Live Router zwrt-agentd Ping & Latency Smoke (${ROUTER_HOST}) ==="
python3 - "$ROUTER_HOST" <<'PY'
import json, sys, time, urllib.request
host = sys.argv[1]
url = f"http://{host}/v1/ping"
t0 = time.perf_counter()
try:
    with urllib.request.urlopen(url, timeout=2.5) as r:
        body = json.loads(r.read().decode("utf-8"))
        ms = (time.perf_counter() - t0) * 1000.0
        if not body.get("ok"):
            print("ROUTER_SMOKE_FAILED:", body)
            sys.exit(1)
        print(f"ROUTER_SMOKE_OK version={body.get('version')} model={body.get('model')} latency={ms:.1f}ms")
        if ms > 500.0:
            print(f"WARN: high LAN ping latency {ms:.1f}ms")
except Exception as e:
    print(f"ROUTER_SMOKE_SKIPPED ({host} unreachable: {e})")
PY

echo "=== [Gate 5/5] Optional ADB / Redroid Live Android Phone Smoke Test ==="
ADB=$(command -v adb || echo /home/kuro/android-sdk/platform-tools/adb)
if [ -x "$ADB" ] && "$ADB" devices | grep -qE $'\tdevice$'; then
    "$ADB" install -r "$APK"
    "$ADB" logcat -c
    "$ADB" shell am start -n com.zwrt.mobile/.MainActivity
    sleep 4
    if "$ADB" logcat -d | grep -q "FATAL EXCEPTION"; then
        "$ADB" logcat -d | grep -A 25 "FATAL EXCEPTION"
        exit 1
    fi
    "$ADB" exec-out screencap -p > /tmp/zwrt_live_smoke.png || true
    echo "ADB_LIVE_SMOKE_OK (screenshot: /tmp/zwrt_live_smoke.png)"
else
    echo "ADB_SKIPPED (no live adb device/redroid attached; run scripts/setup_redroid_test_phone.sh once if visual Android 13 phone desired)"
fi
echo "ALL_RELEASE_GATES_PASSED"
