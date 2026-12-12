# TVX Preview 2 runtime acceptance

The CMS fixture exposes an ordered TVBox-style repository list, a failing
configuration, overlapping site and media IDs, conflicting editions, and
controlled media failures. Serve an original, locally generated H.264 clip
of at least 30 seconds via the fixture.

```sh
ffmpeg -f lavfi -i testsrc2=size=320x180:rate=24 -f lavfi -i sine=frequency=520 \
  -t 45 -c:v libx264 -preset ultrafast -profile:v baseline -pix_fmt yuv420p \
  -c:a aac -movflags +faststart -y /tmp/tvx-fixture.mp4
python3 cms.py --media /tmp/tvx-fixture.mp4
```

Use an isolated API 23 or later Android test device. Package the harness with
`javac --release 8`, `d8 --min-api 23` and `aapt` using the harness manifest.
Sign the harness and a copy of the application APK with the same test-only
key, then install both. Grant the app's storage permissions on the test
device where applicable. The harness talks to the Android emulator's host
address by default. Pass another fixture URL with `-e base URL` if needed.

```sh
adb shell am instrument -w tvx.acceptance/.Preview2Acceptance
```

Check each reported case together with device logcat and the fixture request
log. The player cases require both an active player and an advancing media
position. The resume case injects two engine errors after actual playback.
The APK copied and re-signed for instrumentation uses the same application
payload. Keep the original signed Actions artifact for distribution.
