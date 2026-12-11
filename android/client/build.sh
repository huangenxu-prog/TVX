#!/usr/bin/env bash
# Compile the TVX client against the pinned TVBoxOS player, without building
# or exposing the old source-centric launcher. No production server changes.
set -euo pipefail
REV=89ec1b7504426b3ff5e9d0996c3bbf50c9d2eff0
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="$ROOT/.tvx-client-upstream"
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
p=Path("app/build.gradle")
s=p.read_text()
old="applicationId 'com.github.tvbox.osc.jun'"
assert s.count(old)==1
p.write_text(s.replace(old,"applicationId 'com.huangenxu.tvx'"))
# The upstream Python module is not used in this application. Remove it
# from project configuration to avoid requiring its Windows Python path.
p=Path("settings.gradle")
s=p.read_text()
p.write_text("\n".join(line for line in s.splitlines() if "':pyramid'" not in line)+"\n")
p=Path("app/build.gradle")
s=p.read_text()
p.write_text("\n".join(line for line in s.splitlines() if 'project(":pyramid")' not in line)+"\n")
p=Path("build.gradle")
s=p.read_text()
p.write_text("\n".join(line for line in s.splitlines() if "classpath" not in line or "com.chaquo.python" not in line)+"\n")
PY
mkdir -p app/src/main/java/com/huangenxu/tvx
cp "$ROOT/android/client/src/com/huangenxu/tvx/"*.java app/src/main/java/com/huangenxu/tvx/
cp "$ROOT/android/client/AndroidManifest.xml" app/src/main/AndroidManifest.xml
chmod +x gradlew
./gradlew --no-daemon --stacktrace :app:assembleJava32Debug
APK="$(find app/build/outputs/apk/java32/debug -name '*.apk' -print -quit)"
test -n "$APK"
mkdir -p "$ROOT/client-output"
cp "$APK" "$ROOT/client-output/TVX-arm32-development.apk"
echo TVX_CLIENT_COMPILE_OK
