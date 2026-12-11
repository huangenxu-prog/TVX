#!/usr/bin/env bash
# Disposable Linux compatibility pilot. No production catalog, no external spider.
set -euo pipefail
REV=db787fdcb2a0a131a732aa8eb6de568beef60607
JAVA_BIN="${JAVA_BIN:-/usr/bin/java}"
JAVAC_BIN="${JAVAC_BIN:-/usr/bin/javac}"
export JAVA_BIN JAVAC_BIN
"$JAVA_BIN" -version 2>&1
"$JAVAC_BIN" -version
W=$(mktemp -d /tmp/tvx-spider-pilot.XXXXXX)
PID=""
cleanup() {
    if [ -n "$PID" ]; then kill "$PID" 2>/dev/null || true; wait "$PID" 2>/dev/null || true; fi
    rm -rf -- "$W"
}
trap cleanup EXIT
export HOME="$W"
cd "$W"
git init -q upstream
git -C upstream remote add origin https://github.com/honey52160/mytvbox.git
timeout 90s git -C upstream fetch --depth 1 origin "$REV"
git -C upstream checkout --detach FETCH_HEAD
test "$(git -C upstream rev-parse HEAD)" = "$REV"
cd upstream/tvbox-spider-server

# Remove shipped user configuration before any host process starts.
printf '%s\n' '{"version":1,"sources":[]}' > config/sources.json
: > config/user-config.json
printf '%s\n' '{"port":9978,"bind":"127.0.0.1","sites":[{"key":"pilot","name":"TVX JVM fixture","api":"csp_TvxPilot","type":3,"jar":"plugins/tvx-pilot.jar","ext":""}]}' > config/spiders.json

# This revision ignores config.bind. Explicitly change the actual listen address.
python3 - <<'PY'
from pathlib import Path
p=Path("src/com/github/catvod/host/HostMain.java")
s=p.read_text()
old='String bind = "0.0.0.0";'
assert s.count(old)==1
p.write_text(s.replace(old,'String bind = "127.0.0.1";'))
PY

echo "===== DEPENDENCIES ====="
timeout 240s bash tools/fetch-deps.sh
# README lists Rhino, but the inspected fetch script does not.
if [ ! -s libs/rhino-1.7.14.jar ]; then
    curl -fsSL --connect-timeout 10 --max-time 60 \
      https://maven.aliyun.com/repository/public/org/mozilla/rhino/1.7.14/rhino-1.7.14.jar \
      -o libs/rhino-1.7.14.jar
fi
echo "===== HOST BUILD ====="
timeout 120s bash build.sh

# The README's prebuilt demo JARs were not present at this commit.
# Build a minimal local fixture from source to test the actual JVM loader.
mkdir -p "$W/fixture-classes" plugins
cat > "$W/TvxPilot.java" <<'JAVA'
package com.github.catvod.spider;
import com.github.catvod.crawler.Spider;
public class TvxPilot extends Spider {
    @Override public String homeContent(boolean filter) {
        return "{\"class\":[{\"type_id\":\"test\",\"type_name\":\"TVX pilot\"}],\"list\":[{\"vod_id\":\"tvx-fixture\",\"vod_name\":\"Local JVM fixture\"}]}";
    }
}
JAVA
"$JAVAC_BIN" -cp "build/classes:libs/*" -d "$W/fixture-classes" "$W/TvxPilot.java"
"$(dirname "$JAVAC_BIN")/jar" cf plugins/tvx-pilot.jar -C "$W/fixture-classes" .

echo "===== LOCAL JVM START ====="
"$JAVA_BIN" -Xms32m -Xmx192m -XX:ActiveProcessorCount=1 \
    --add-modules jdk.httpserver -Dfile.encoding=UTF-8 -Dtvbox.home="$PWD" \
    -cp "build/classes:libs/*" com.github.catvod.host.HostMain --no-warmup > "$W/host.log" 2>&1 &
PID=$!
ready=0
for _ in $(seq 1 20); do
    kill -0 "$PID" 2>/dev/null || { cat "$W/host.log"; exit 1; }
    if curl -fsS --max-time 2 http://127.0.0.1:9978/health > "$W/health.json" 2>/dev/null; then
        ready=1; break
    fi
    sleep 1
done
if [ "$ready" != 1 ]; then cat "$W/host.log"; exit 1; fi
cat "$W/health.json"; echo
curl -fsS --max-time 10 'http://127.0.0.1:9978/api/spider/pilot?do=home&filter=1' > "$W/home.json"
python3 - "$W/home.json" <<'PY'
import json,sys
d=json.load(open(sys.argv[1]))
assert d["list"][0]["vod_id"]=="tvx-fixture",d
print(json.dumps(d,ensure_ascii=False))
PY
ps -p "$PID" -o pid,rss,%cpu,etime
echo "TVX_SPIDER_JVM_PILOT_OK"
echo "DEX conversion and real authorized providers are NOT tested by this pilot."
