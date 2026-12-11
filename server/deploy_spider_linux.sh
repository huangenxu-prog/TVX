#!/usr/bin/env bash
# Install the verified Java host independently from TVX and BusX.
# Default source list is empty; only reviewed, explicitly authorized plugins may be added.
set -euo pipefail
REV=db787fdcb2a0a131a732aa8eb6de568beef60607
BASE=/opt/tvx-spider
RELEASE="$BASE/$REV"
W=$(mktemp -d /tmp/tvx-spider-deploy.XXXXXX)
trap 'rm -rf -- "$W"' EXIT
export JAVA_BIN=/usr/bin/java JAVAC_BIN=/usr/bin/javac
"$JAVA_BIN" -version
if ! sudo test -f "$RELEASE/build/tvbox-spider-server.jar"; then
    git init -q "$W/upstream"
    git -C "$W/upstream" remote add origin https://github.com/honey52160/mytvbox.git
    timeout 90s git -C "$W/upstream" fetch --depth 1 origin "$REV"
    git -C "$W/upstream" checkout --detach FETCH_HEAD
    test "$(git -C "$W/upstream" rev-parse HEAD)" = "$REV"
    cd "$W/upstream/tvbox-spider-server"
    python3 - <<'PY'
from pathlib import Path
p=Path("src/com/github/catvod/host/HostMain.java")
s=p.read_text()
old='String bind = "0.0.0.0";'
assert s.count(old)==1
p.write_text(s.replace(old,'String bind = "127.0.0.1";'))
PY
    timeout 240s bash tools/fetch-deps.sh
    if [ ! -s libs/rhino-1.7.14.jar ]; then
        curl -fsSL --connect-timeout 10 --max-time 60 \
          https://maven.aliyun.com/repository/public/org/mozilla/rhino/1.7.14/rhino-1.7.14.jar \
          -o libs/rhino-1.7.14.jar
    fi
    timeout 120s bash build.sh
    # Install artifacts only. Never copy upstream user/source/plugin configs.
    sudo install -d -m 0755 "$BASE"
    STAGE=$(sudo mktemp -d "$BASE/.stage.XXXXXX")
    sudo cp -a build libs "$STAGE/"
    sudo install -m 0644 "$W/upstream/LICENSE" "$STAGE/LICENSE"
    sudo chown -R root:root "$STAGE"
    sudo chmod -R a+rX,go-w "$STAGE"
    sudo chmod 0755 "$STAGE"
    sudo mv -T "$STAGE" "$RELEASE"
fi

cat > "$W/prepare.sh" <<'PREPARE'
#!/bin/sh
set -eu
ROOT=/var/lib/tvx-spider
mkdir -p "$ROOT/config" "$ROOT/plugins" "$ROOT/data"
ln -sfn /opt/tvx-spider/current/build "$ROOT/build"
ln -sfn /opt/tvx-spider/current/libs "$ROOT/libs"
if [ ! -e "$ROOT/config/spiders.json" ]; then
    printf '%s\n' '{"port":9978,"bind":"127.0.0.1","sites":[]}' > "$ROOT/config/spiders.json"
fi
if [ ! -e "$ROOT/config/sources.json" ]; then
    printf '%s\n' '{"version":1,"sources":[]}' > "$ROOT/config/sources.json"
fi
if [ ! -e "$ROOT/config/user-config.json" ]; then
    : > "$ROOT/config/user-config.json"
fi
PREPARE

cat > "$W/tvx-spider.service" <<'UNIT'
[Unit]
Description=TVX Java Spider host (loopback only)
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
DynamicUser=yes
StateDirectory=tvx-spider
StateDirectoryMode=0700
WorkingDirectory=/var/lib/tvx-spider
ExecStartPre=/bin/sh /opt/tvx-spider/prepare.sh
ExecStart=/usr/bin/java -Xms32m -Xmx192m -XX:ActiveProcessorCount=1 --add-modules jdk.httpserver -Dfile.encoding=UTF-8 -Dtvbox.home=/var/lib/tvx-spider -cp /opt/tvx-spider/current/build/classes:/opt/tvx-spider/current/libs/* com.github.catvod.host.HostMain --no-warmup
Restart=on-failure
RestartSec=3
MemoryHigh=300M
MemoryMax=450M
CPUWeight=20
TasksMax=96
NoNewPrivileges=yes
PrivateTmp=yes
ProtectSystem=strict
ProtectHome=yes
UMask=0077
TimeoutStopSec=15

[Install]
WantedBy=multi-user.target
UNIT

sudo ln -sfn "$RELEASE" "$BASE/current"
sudo install -m 0755 "$W/prepare.sh" "$BASE/prepare.sh"
sudo install -m 0644 "$W/tvx-spider.service" /etc/systemd/system/tvx-spider.service
sudo systemctl daemon-reload
sudo systemctl enable tvx-spider.service
sudo systemctl restart tvx-spider.service
if ! curl -fsS --retry 12 --retry-connrefused --retry-delay 1 --max-time 3 http://127.0.0.1:9978/health; then
    sudo journalctl -u tvx-spider.service -n 40 --no-pager
    exit 1
fi
echo
sudo systemctl show tvx-spider.service -p ActiveState -p MainPID -p MemoryCurrent
echo "TVX_SPIDER_DEPLOY_OK"
echo "No third-party source installed; existing TVX catalog remains unchanged."
