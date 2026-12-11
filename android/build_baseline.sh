#!/usr/bin/env bash
# Build a separate TVX compatibility baseline from a pinned, AGPL upstream.
set -euo pipefail
REV=6863564c47aff638949363fbac37c61bcfbf4e54
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$ROOT/.tvx-android-upstream"
OUT="$ROOT/android-output"
if [ ! -d "$WORK/.git" ]; then
    git init -q "$WORK"
    git -C "$WORK" remote add origin https://github.com/lunatickochiya/Y-TVBOX.git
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
old="applicationId 'com.github.ytvbox.osc'"
assert s.count(old)==1
s=s.replace(old,"applicationId 'com.huangenxu.tvx'")
s=s.replace("applicationId 'com.github.ytvbox.osc.hisense'","applicationId 'com.huangenxu.tvx.hisense'")
assert "minSdkVersion 21" in s
p.write_text(s)
for p in Path("app/src/main/res").glob("values*/strings.xml"):
    s=p.read_text()
    s=re.sub(r'(<string name="app_name">)[^<]*(</string>)',r'\g<1>TVX\g<2>',s)
    p.write_text(s)
p=Path("gradle/wrapper/gradle-wrapper.properties")
s=p.read_text()
s=s.replace("https://mirrors.cloud.tencent.com/gradle/","https://services.gradle.org/distributions/")
p.write_text(s)
# Do not preconfigure any remote content or plugins.
PY
chmod +x gradlew
./gradlew --no-daemon --stacktrace \
  :app:assembleArmeabiGenericNormalRegularDebug \
  :app:assembleArm64GenericNormalRegularDebug
mkdir -p "$OUT"
python3 - "$OUT" <<'PY'
import pathlib,shutil,sys
out=pathlib.Path(sys.argv[1])
for abi in ("armeabi","arm64"):
    files=list(pathlib.Path("app/build/outputs/apk").glob(f"{abi}/generic/normal/regular/debug/*.apk"))
    if not files:
        files=[p for p in pathlib.Path("app/build/outputs/apk").rglob("*.apk") if abi in p.name and "debug" in p.name]
    assert len(files)==1, (abi,files)
    shutil.copy2(files[0],out/f"TVX-baseline-{abi}-debug.apk")
PY
# Preserve corresponding modified source and upstream copyright notices.
git diff --binary > "$OUT/TVX-upstream.patch"
printf '%s\n' "$REV" > "$OUT/UPSTREAM_COMMIT.txt"
cp LICENSE "$OUT/LICENSE-AGPL-3.0.txt"
# Archive tracked source including local modifications; do not include signing keys.
git ls-files -z | tar --null -T - --exclude='signing' --exclude='signing/*' -czf "$OUT/TVX-corresponding-source.tar.gz"
cd "$OUT"
sha256sum *.apk > SHA256SUMS.txt
echo TVX_ANDROID_BASELINE_BUILD_OK
