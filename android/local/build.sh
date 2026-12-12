#!/usr/bin/env bash
# Build the existing TVX UI against the pinned, complete TVBoxOS java32 runtime.
set -euo pipefail
REV=89ec1b7504426b3ff5e9d0996c3bbf50c9d2eff0
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="$ROOT/.tvx-local-upstream"
OUT="$ROOT/local-output"
if [ ! -d "$WORK/.git" ]; then
  git init -q "$WORK"
  git -C "$WORK" remote add origin https://github.com/q215613905/TVBoxOS.git
fi
if ! git -C "$WORK" cat-file -e "$REV^{commit}" 2>/dev/null; then
  git -C "$WORK" fetch --depth 1 origin "$REV"
fi
git -C "$WORK" checkout --detach --force "$REV"
cd "$WORK"
export TVX_ROOT="$ROOT"
python3 - <<'PY'
from pathlib import Path
import json, os, re, shutil
import xml.etree.ElementTree as ET
root=Path(os.environ["TVX_ROOT"])
app=Path("app")
java=app/"src/main/java/com/huangenxu/tvx"
java.mkdir(parents=True,exist_ok=True)
for p in (root/"android/client/src/com/huangenxu/tvx").glob("*.java"):
    shutil.copy2(p,java/p.name)
shutil.copy2(root/"android/local/LocalGateway.java",java/"LocalGateway.java")
# The upstream module generates BuildConfig under its own namespace.
default=os.environ.get("TVX_DEFAULT_SOURCE","")
(java/"BuildConfig.java").write_text("package com.huangenxu.tvx;\nfinal class BuildConfig { static final String DEFAULT_GATEWAY = "+json.dumps(default,ensure_ascii=True)+"; }\n")
p=java/"Gateway.java"
s=p.read_text()
start=s.index("        Uri uri=Uri.parse(base);")
end=s.index("\n    }",start)
s=s[:start]+"        this.base=base;"+s[end:]
start=s.index("        Uri.Builder b=Uri.parse(base+path).buildUpon();")
end=s.index("\n    JSONObject catalog(",start)
s=s[:start]+"        return LocalGateway.get(base,path,args);\n    }\n"+s[end:]
p.write_text(s)
p=java/"MainActivity.java"
s=p.read_text().replace('prefs.getString("base",BuildConfig.DEFAULT_GATEWAY)','prefs.getString("local_source",BuildConfig.DEFAULT_GATEWAY)').replace('putString("base",b)','putString("local_source",b)')
s=s.replace("TVX 服务地址","TVBox 片源地址").replace("设置服务地址","设置片源地址").replace("服务地址无效","片源地址无效")
p.write_text(s)
# Keep the exact TVX activity UI and its theme, and upstream initialization.
shutil.copy2(root/"android/client/res/values/styles.xml",app/"src/main/res/values/tvx_styles.xml")
p=app/"build.gradle"
s=p.read_text()
assert s.count("applicationId 'com.github.tvbox.osc.jun'")==1
s=s.replace("applicationId 'com.github.tvbox.osc.jun'","applicationId 'com.huangenxu.tvx'")
s=s.replace("minSdkVersion 19","minSdkVersion 23")
# java32 uses src/normal/java; Python flavors are not required and the
# upstream pyramid project has a Windows-specific Python executable.
for flavor in ("python","python32","python64"):
    s=s.replace('    '+flavor+'Implementation project(":pyramid")','')
p.write_text(s)
p=Path("settings.gradle")
s=p.read_text()
assert "include ':pyramid'" in s
p.write_text(s.replace("include ':pyramid'",""))
p=Path("build.gradle")
s=p.read_text()
p.write_text(s.replace('        classpath "com.chaquo.python:gradle:12.0.1"',''))
p=app/"src/main/AndroidManifest.xml"
ET.register_namespace("android","http://schemas.android.com/apk/res/android")
a="{http://schemas.android.com/apk/res/android}"
tree=ET.parse(p)
manifest=tree.getroot()
application=manifest.find("application")
application.set(a+"label","TVX")
application.set(a+"allowBackup","false")
ET.register_namespace("tools","http://schemas.android.com/tools")
application.set("{http://schemas.android.com/tools}replace","android:allowBackup")
for activity in application.findall("activity"):
    for intent in activity.findall("intent-filter"):
        if any(x.get(a+"name")=="android.intent.action.MAIN" for x in intent.findall("action")):
            activity.remove(intent)
            activity.set(a+"exported","false")
for name,exported in [("MainActivity","true"),("PlaybackActivity","false")]:
    activity=ET.SubElement(application,"activity",{a+"name":"com.huangenxu.tvx."+name,a+"exported":exported,a+"theme":"@style/TvxTheme",a+"screenOrientation":"landscape"})
    if exported=="true":
        intent=ET.SubElement(activity,"intent-filter")
        ET.SubElement(intent,"action",{a+"name":"android.intent.action.MAIN"})
        for cat in ["LAUNCHER","LEANBACK_LAUNCHER"]:
            ET.SubElement(intent,"category",{a+"name":"android.intent.category."+cat})
tree.write(p,encoding="utf-8",xml_declaration=True)
# Keep the parser's HTTP proxy private to this television.
p=app/"src/main/java/com/github/tvbox/osc/server/RemoteServer.java"
s=p.read_text()
assert s.count("super(port);")==1
p.write_text(s.replace("super(port);",'super("127.0.0.1", port);'))
assets=app/"src/main/assets"
assets.mkdir(exist_ok=True)
shutil.copy2("LICENSE",assets/"TVBoxOS-LICENSE.txt")
for p in (root/"android/client/notices").glob("*.txt"):
    shutil.copy2(p,assets/p.name)
PY
chmod +x gradlew
./gradlew --no-daemon --stacktrace :app:assembleJava32Debug
mkdir -p "$OUT"
python3 - "$OUT" <<'PY'
from pathlib import Path
import shutil,sys
files=list(Path("app/build/outputs/apk/java32/debug").glob("*.apk"))
assert len(files)==1,files
shutil.copy2(files[0],Path(sys.argv[1])/"TVX-arm32-local-candidate.apk")
PY
git diff --binary > "$OUT/TVX-upstream.patch"
printf '%s\n' "$REV" > "$OUT/UPSTREAM_COMMIT.txt"
cp LICENSE "$OUT/LICENSE-AGPL-3.0.txt"
# Include TVX's new sources and overlay script in addition to upstream tracked sources.
git ls-files -z | tar --exclude='signing' --exclude='signing/*' -czf "$OUT/TVX-upstream-source.tar.gz" --null -T -
tar -C "$ROOT" -czf "$OUT/TVX-overlay-source.tar.gz" android/client android/local
cd "$OUT"
sha256sum *.apk > SHA256SUMS.txt
echo TVX_LOCAL_COMPILE_OK
