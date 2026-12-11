#!/usr/bin/env bash
# TVBoxOS 32-bit compatibility pilot. Does not alter the deployed server.
set -euo pipefail
REV=89ec1b7504426b3ff5e9d0996c3bbf50c9d2eff0
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$ROOT/.tvx-tvboxos-upstream"
OUT="$ROOT/tvboxos-output"
if [ ! -d "$WORK/.git" ]; then
    git init -q "$WORK"
    git -C "$WORK" remote add origin https://github.com/q215613905/TVBoxOS.git
fi
git -C "$WORK" fetch --depth 1 origin "$REV"
git -C "$WORK" checkout --detach --force FETCH_HEAD
test "$(git -C "$WORK" rev-parse HEAD)" = "$REV"
cd "$WORK"
python3 - <<'PY'
from pathlib import Path
import re
p=Path("app/build.gradle")
s=p.read_text()
old="applicationId 'com.github.tvbox.osc.jun'"
assert s.count(old)==1
p.write_text(s.replace(old,"applicationId 'com.huangenxu.tvx.compat'"))
for p in Path("app/src/main/res").glob("values*/strings.xml"):
    s=p.read_text()
    s=re.sub(r'(<string name="app_name">)[^<]*(</string>)',r'\g<1>TVX Compat\g<2>',s)
    p.write_text(s)
# Replicate the known working TV's player selection as a default only.
p=Path("app/src/main/java/com/github/tvbox/osc/base/App.java")
s=p.read_text()
old="Hawk.put(HawkConfig.PLAY_TYPE, 2);"
assert s.count(old)==2
s=s.replace(old,"Hawk.put(HawkConfig.PLAY_TYPE, 1);")
needle="Hawk.put(HawkConfig.PLAYER_IS_LIVE, false);"
assert s.count(needle)==1
s=s.replace(needle,needle+'\n        if (!Hawk.contains(HawkConfig.PLAY_RENDER)) Hawk.put(HawkConfig.PLAY_RENDER, 1);\n        if (!Hawk.contains(HawkConfig.IJK_CODEC)) Hawk.put(HawkConfig.IJK_CODEC, "硬解码");')
p.write_text(s)
# No third-party content source is preconfigured.
PY
chmod +x gradlew
./gradlew --no-daemon --stacktrace :app:assembleJava32Debug
mkdir -p "$OUT"
python3 - "$OUT" <<'PY'
import pathlib, shutil, sys
files=list(pathlib.Path("app/build/outputs/apk/java32/debug").glob("*.apk"))
assert len(files)==1, files
shutil.copy2(files[0],pathlib.Path(sys.argv[1])/"TVX-TVBoxOS-arm32-debug.apk")
PY
git diff --binary > "$OUT/TVX-upstream.patch"
printf '%s\n' "$REV" > "$OUT/UPSTREAM_COMMIT.txt"
cp LICENSE "$OUT/LICENSE-AGPL-3.0.txt"
git ls-files -z | tar --exclude='signing' --exclude='signing/*' -czf "$OUT/TVX-corresponding-source.tar.gz" --null -T -
cd "$OUT"
sha256sum *.apk > SHA256SUMS.txt
echo TVX_TVBOXOS_ARM32_BUILD_OK
