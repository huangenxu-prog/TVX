#!/usr/bin/env bash
# Disposable Linux compatibility pilot. No production catalog, no external spider.
set -euo pipefail
TVX_SERVER="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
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

echo "===== LOCAL DEX FIXTURE ====="
mkdir -p "$W/smali"
cat > "$W/smali/TvxDex.smali" <<'SMALI'
.class public Lcom/github/catvod/spider/TvxDex;
.super Lcom/github/catvod/crawler/Spider;

.method public constructor <init>()V
    .registers 1
    invoke-direct {p0}, Lcom/github/catvod/crawler/Spider;-><init>()V
    return-void
.end method

.method public homeContent(Z)Ljava/lang/String;
    .registers 3
    const-string v0, "{\"class\":[{\"type_id\":\"movie\",\"type_name\":\"电影\"}],\"list\":[{\"vod_id\":\"dex-fixture\",\"vod_name\":\"Local DEX fixture\"}]}"
    return-object v0
.end method

.method public categoryContent(Ljava/lang/String;Ljava/lang/String;ZLjava/util/HashMap;)Ljava/lang/String;
    .registers 6
    const-string v0, "{\"list\":[{\"vod_id\":\"dex-fixture\",\"vod_name\":\"Local DEX fixture\"}]}"
    return-object v0
.end method

.method public detailContent(Ljava/util/List;)Ljava/lang/String;
    .registers 3
    const-string v0, "{\"list\":[{\"vod_id\":\"dex-fixture\",\"vod_name\":\"Local DEX fixture\",\"vod_year\":\"2008\",\"vod_play_from\":\"direct\",\"vod_play_url\":\"正片$fixture-token\"}]}"
    return-object v0
.end method

.method public playerContent(Ljava/lang/String;Ljava/lang/String;Ljava/util/List;)Ljava/lang/String;
    .registers 5
    const-string v0, "{\"parse\":0,\"url\":\"https://example.org/fixture.mp4\"}"
    return-object v0
.end method
SMALI
"$JAVA_BIN" -Xmx128m -cp "libs/dex2jar/*" com.googlecode.d2j.smali.SmaliCmd -o "$W/classes.dex" "$W/smali"
test -s "$W/classes.dex"
"$(dirname "$JAVAC_BIN")/jar" cf plugins/tvx-dex.jar -C "$W" classes.dex
python3 - <<'PY'
import json
from pathlib import Path
p=Path("config/spiders.json")
d=json.loads(p.read_text())
d["sites"].append({"key":"dex","name":"TVX DEX fixture","api":"csp_TvxDex","type":3,"jar":"plugins/tvx-dex.jar","ext":""})
p.write_text(json.dumps(d))
PY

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
echo "===== DEX LOAD AND PLAYBACK CONTRACT ====="
for action in 'home&filter=1' 'category&tid=movie&pg=1&filter=1' 'detail&ids=dex-fixture' 'player&flag=direct&id=fixture-token'; do
    curl -fsS --max-time 10 "http://127.0.0.1:9978/api/spider/dex?do=$action"
    echo
done
test -s plugins/tvx-dex-jvm.jar
curl -fsS --max-time 10 'http://127.0.0.1:9978/api/spider/dex?do=player&flag=direct&id=fixture-token' | python3 -c 'import json,sys; d=json.load(sys.stdin); assert d["url"]=="https://example.org/fixture.mp4",d; print("TVX_SPIDER_DEX_PILOT_OK")'
ps -p "$PID" -o pid,rss,%cpu,etime
echo "===== TVX UNIFIED CATALOG BRIDGE ====="
PYTHONDONTWRITEBYTECODE=1 PYTHONPATH="$TVX_SERVER" TVX_DB="$W/bridge.sqlite3" python3 - <<'PY'
import tvx,t4_catalog
from spider_adapter import SpiderClient
source={"id":"local_dex","authorized":True,"format":"spider","site_key":"dex","kinds":{"movie":"movie"}}
client=SpiderClient(source)
assert client.home()["class"][0]["type_id"]=="movie"
assert t4_catalog.ingest(source)==1
total,rows=tvx.catalog()
assert total==1
item=rows[0]["id"]
assert t4_catalog.episodes(item)==["正片"]
offers,known=t4_catalog.resolve(item,"正片",sources={"local_dex":source})
assert known and offers[0]["url"]=="https://example.org/fixture.mp4"
print("TVX_SPIDER_CATALOG_BRIDGE_OK")
PY
echo "Fixture URL is intentionally synthetic; no external provider or real playback tested."
