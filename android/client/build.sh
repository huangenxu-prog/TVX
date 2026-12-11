#!/usr/bin/env bash
# Stage the existing TVX client with the unchanged ARM32 IJK binaries.
set -euo pipefail
REV=89ec1b7504426b3ff5e9d0996c3bbf50c9d2eff0
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="$ROOT/.tvx-client-upstream"
if [ ! -d "$WORK/.git" ]; then
  git init -q "$WORK"
  git -C "$WORK" remote add origin https://github.com/q215613905/TVBoxOS.git
fi
if ! git -C "$WORK" cat-file -e "$REV^{commit}" 2>/dev/null; then
  git -C "$WORK" fetch --depth 1 origin "$REV"
fi
git -C "$WORK" checkout --detach "$REV"
cd "$WORK"
STAGE="$WORK/tvx-build"
rm -rf "$STAGE/src"
mkdir -p "$STAGE/src/main/java" "$STAGE/src/main/jniLibs/armeabi-v7a" "$STAGE/src/main/assets"
cp -R "$ROOT/android/client/src/com" "$STAGE/src/main/java/"
cp -R player/src/main/java/tv "$STAGE/src/main/java/"
# IJK-owned sample views reference upstream UI resources. TVX uses SurfaceView directly.
rm -rf "$STAGE/src/main/java/tv/danmaku/ijk/media/player/demo"
for lib in ijkffmpeg ijksdl player; do
  cp "player/src/main/jniLibs/armeabi-v7a/lib${lib}.so" "$STAGE/src/main/jniLibs/armeabi-v7a/"
done
cp LICENSE "$STAGE/src/main/assets/TVBoxOS-LICENSE.txt"
cp "$ROOT/android/client/notices/"*.txt "$STAGE/src/main/assets/"
cp "$ROOT/android/client/PLAYER-SOURCE.md" "$STAGE/src/main/assets/"
cp "$ROOT/android/client/AndroidManifest.xml" "$STAGE/src/main/AndroidManifest.xml"
cp -R "$ROOT/android/client/res" "$STAGE/src/main/"
cp "$ROOT/android/client/client.gradle" "$STAGE/build.gradle"
cat > "$STAGE/settings.gradle" <<'GRADLE'
pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = 'TVX'
GRADLE
printf '%s\n' 'android.useAndroidX=true' > "$STAGE/gradle.properties"
bash gradlew -p "$STAGE" --no-daemon --stacktrace assembleDebug "$@"
mkdir -p "$ROOT/client-output"
cp "$STAGE/build/outputs/apk/debug/TVX-debug.apk" "$ROOT/client-output/TVX-arm32-development.apk"
echo TVX_CLIENT_COMPILE_OK
