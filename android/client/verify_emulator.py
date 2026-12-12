#!/usr/bin/env python3
"""Exercise the installed TVX ARM32 build via D-pad only on a native or explicitly translated emulator."""
import argparse
import json
import re
import subprocess
import time
from pathlib import Path
from xml.etree import ElementTree as ET

PACKAGE = "com.huangenxu.tvx"
MAIN = PACKAGE + "/.MainActivity"
CHECKS = []


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=75).decode(errors="replace").strip()


def wait_for(callback, label, timeout=45):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        result = callback()
        if result:
            return result
        time.sleep(0.6)
    raise AssertionError(label)


def keys(*events):
    adb("shell", "input", "keyevent", *map(str, events))


def ui():
    path = "/sdcard/tvx-ui.xml"
    # A failed dump can leave the previous screen XML behind. Never reuse it.
    adb("shell", "rm", "-f", path)
    result = adb("shell", "uiautomator", "dump", path)
    if "dumped to" not in result:
        return []
    data = adb("shell", "cat", path)
    return list(ET.fromstring(data).iter("node"))


def label(node):
    return node.get("content-desc") or node.get("text") or ""


def center(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    return (x1 + x2) // 2, (y1 + y2) // 2


def focus(target):
    for _ in range(16):
        nodes = ui()
        current = next((n for n in nodes if n.get("focused") == "true"), None)
        matches = [n for n in nodes if n.get("focusable") == "true" and label(n) == target]
        if not matches:
            raise AssertionError(f"Missing focusable target {target!r}: {[(label(n), n.get('focusable'), n.get('focused')) for n in nodes]}")
        if current is None:
            # A phone-style emulator may launch in touch mode. A real D-pad
            # event exits touch mode; never use a tap to fake remote navigation.
            keys(20)
            continue
        if label(current) == target:
            return
        x, y = center(current)
        tx, ty = min(map(center, matches), key=lambda pos: abs(pos[0]-x)+abs(pos[1]-y))
        dx, dy = tx - x, ty - y
        if abs(dy) > 30:
            keys(19 if dy < 0 else 20)
        elif dx != 0:
            keys(21 if dx < 0 else 22)
        else:
            break
    raise AssertionError(f"D-pad could not focus {target!r}")


def visible(name):
    return any(label(n) == name for n in ui())


def record(name, **details):
    CHECKS.append(dict(check=name, status="pass", **details))
    print(f"PASS {name}", flush=True)


def events():
    return adb("logcat", "-d", "-s", "TVXPlayback:I", "*:S")


def count(value):
    return events().count(value)


def rendered(fmt, before):
    wait_for(lambda: count("first-frame " + fmt) > before, "missing real IJK first frame: " + fmt)
    time.sleep(0.6)


def shot(out, filename):
    data = subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=30)
    assert data.startswith(b"\x89PNG\r\n\x1a\n"), "bad emulator screenshot"
    (out / (filename + ".png")).write_bytes(data)


def select(target):
    focus(target)
    keys(23)


def memory(out, stage):
    info = adb("shell", "dumpsys", "meminfo", PACKAGE)
    (out / f"mem-{stage}.txt").write_text(info)
    row = re.search(r"^\s*TOTAL\s+(\d+)", info, re.M)
    assert row, info
    return int(row[1])


def main():
    cli = argparse.ArgumentParser()
    cli.add_argument("--apk", required=True)
    cli.add_argument("--output", required=True, type=Path)
    cli.add_argument("--translated-api28", action="store_true", help="Partial coverage: API 28 x86 with ARMv7 native bridge")
    args = cli.parse_args()
    out = args.output
    out.mkdir(parents=True, exist_ok=True)
    assert adb("shell", "getprop", "ro.kernel.qemu") == "1"
    sdk = adb("shell", "getprop", "ro.build.version.sdk")
    abi = adb("shell", "getprop", "ro.product.cpu.abi")
    abis = adb("shell", "getprop", "ro.product.cpu.abilist")
    bridge = adb("shell", "getprop", "ro.dalvik.vm.native.bridge")
    (out / "coverage.json").write_text(json.dumps(dict(sdk=sdk, abi=abi, abis=abis, native_bridge=bridge, translated=args.translated_api28, target_device_verified=False), indent=2))
    if args.translated_api28:
        assert sdk == "28" and abi in ("x86", "x86_64"), (sdk, abi)
        assert "armeabi-v7a" in abis.split(",") and bridge not in ("", "0"), (abis, bridge)
    else:
        assert sdk == "23" and abi == "armeabi-v7a", (sdk, abi)
    print(adb("install", "-r", args.apk), flush=True)
    assert adb("shell", "pm", "clear", PACKAGE) == "Success"
    adb("logcat", "-c")
    adb("shell", "input", "keyevent", "82")
    adb("shell", "am", "start", "-n", MAIN)
    wait_for(lambda: visible("测试影视 8"), "home cards did not render")
    focus("测试影视 1")
    shot(out, "01-home")
    record("translated API 28 launch and 4×2 home" if args.translated_api28 else "API 23 ARM32 launch and 4×2 home")
    initial_pss = memory(out, "home")

    select("测试影视 1")
    wait_for(lambda: visible("▶ 播放"), "detail failed")
    shot(out, "02-detail")
    select("加入收藏")
    wait_for(lambda: visible("取消收藏"), "favorite did not save")
    record("detail and favorite toggle")
    select("▶ 播放")
    rendered("mp4", 0)
    shot(out, "03-mp4")
    playing_pss = memory(out, "playing")
    keys(23)
    wait_for(lambda: visible("已暂停"), "remote pause failed")
    keys(22)
    wait_for(lambda: count("seek-complete") > 0, "forward seek failed")
    seek_count = count("seek-complete")
    keys(21)
    wait_for(lambda: count("seek-complete") > seek_count, "backward seek failed")
    keys(22)
    keys(23)
    time.sleep(2)
    keys(4)
    wait_for(lambda: count("released") > 0, "release on back failed")
    select("▶ 播放")
    rendered("mp4", 1)
    wait_for(lambda: count("seek ") >= 4, "saved position was not restored")
    keys(3)
    wait_for(lambda: count("released") >= 2, "release on background failed")
    adb("shell", "am", "start", "-n", MAIN)
    time.sleep(2)
    if not visible("▶ 播放"):
        keys(4)
    wait_for(lambda: visible("▶ 播放"), "return to details failed")
    keys(4)
    record("real MP4, pause, seek both ways, resume, release on exit and background")

    select("测试影视 2")
    wait_for(lambda: visible("选集"), "series details failed")
    select("选集")
    wait_for(lambda: visible("第2集"), "episodes not shown")
    keys(20, 23)
    rendered("hls", 0)
    shot(out, "04-hls-fallback")
    keys(4, 4)
    record("episode picker, first offer error, re-resolve and real HLS first frame")

    attempts = count("attempt ")
    select("测试影视 3")
    wait_for(lambda: visible("▶ 播放"), "exhaustion item details failed")
    select("▶ 播放")
    terminal = count("terminal")
    wait_for(lambda: count("terminal") > terminal or visible("播放失败 · 确认重试"), "exhaustion failed")
    assert count("attempt ") - attempts == 4
    keys(4, 4)
    record("four-attempt ceiling")

    before = count("first-frame hls")
    select("测试影视 4")
    wait_for(lambda: visible("▶ 播放"), "timeout item details failed")
    select("▶ 播放")
    rendered("hls", before)
    assert "failed timeout" in events(), events()
    keys(4, 4)
    record("initial media timeout and next offer")

    select("测试影视 5")
    wait_for(lambda: visible("服务暂时不可用"), "gateway failure was not shown")
    keys(4)
    record("gateway 503 shows retryable error")

    select("⌕ 搜索")
    wait_for(lambda: visible("⌕  搜索片名"), "search keyboard missing")
    select("1")
    select("搜索")
    wait_for(lambda: visible("测试影视 1"), "remote search did not return matches")
    shot(out, "05-search")
    keys(4)
    record("D-pad search and results")
    select("历史")
    wait_for(lambda: visible("测试影视 1"), "history missing played title")
    select("收藏")
    wait_for(lambda: visible("测试影视 1"), "favorites missing saved title")
    record("history and favorites")

    before = count("first-frame hls")
    select("直播")
    rendered("hls", before)
    assert 'name="last_channel">fixture-live<' in adb("shell", "run-as", PACKAGE, "cat", "shared_prefs/tvx.xml")
    keys(23)
    time.sleep(0.5)
    shot(out, "06-live-channel-menu-attempt")
    (out / "live-menu-window.txt").write_text(adb("shell", "dumpsys", "window", "windows"))
    (out / "live-menu-activity.txt").write_text(adb("shell", "dumpsys", "activity", "activities"))
    try:
        wait_for(lambda: visible("直播频道"), "channel menu missing")
    except AssertionError:
        shot(out, "06-live-channel-menu-failure")
        (out / "live-menu-failure-window.txt").write_text(adb("shell", "dumpsys", "window", "windows"))
        raise
    shot(out, "06-live-channel-menu")
    keys(4)
    before = count("first-frame hls")
    keys(20)
    rendered("hls", before)
    assert 'name="last_channel">fixture-live-3<' in adb("shell", "run-as", PACKAGE, "cat", "shared_prefs/tvx.xml")
    before = count("first-frame hls")
    keys(19)
    rendered("hls", before)
    assert 'name="last_channel">fixture-live<' in adb("shell", "run-as", PACKAGE, "cat", "shared_prefs/tvx.xml")
    keys(4)
    wait_for(lambda: visible("CCTV-1"), "back did not exit full-screen live")
    shot(out, "07-live")
    before = count("first-frame hls")
    select("直播")
    rendered("hls", before)
    keys(4)
    record("CCTV-1 default, channel menu, both switch directions, exit and last channel")

    post_pss = memory(out, "after-playback")
    (out / "playback.log").write_text(events())
    record("PSS sampled", home_kib=initial_pss, playing_kib=playing_pss, after_kib=post_pss)


if __name__ == "__main__":
    try:
        main()
    finally:
        import sys
        if "--output" in sys.argv:
            dest = Path(sys.argv[sys.argv.index("--output") + 1])
            dest.mkdir(parents=True, exist_ok=True)
            (dest / "checks.json").write_text(json.dumps(CHECKS, ensure_ascii=False, indent=2))
