#!/usr/bin/env python3
"""Exercise the actual local runtime candidate, not the old HTTP gateway client."""
import argparse
import json
import sys
import time
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"client"))
from verify_emulator import (adb, wait_for, keys, visible, focus, select, rendered,
    count, shot, memory, record, events, CHECKS, PACKAGE, MAIN)

def main():
    cli=argparse.ArgumentParser()
    cli.add_argument("--apk",required=True)
    cli.add_argument("--output",required=True,type=Path)
    a=cli.parse_args()
    out=a.output
    out.mkdir(parents=True,exist_ok=True)
    sdk=adb("shell","getprop","ro.build.version.sdk")
    abi=adb("shell","getprop","ro.product.cpu.abi")
    abis=adb("shell","getprop","ro.product.cpu.abilist")
    bridge=adb("shell","getprop","ro.dalvik.vm.native.bridge")
    assert sdk=="28" and abi in ("x86","x86_64") and "armeabi-v7a" in abis.split(",") and bridge not in ("","0")
    (out/"coverage.json").write_text(json.dumps(dict(sdk=sdk,abi=abi,abis=abis,bridge=bridge,target_device_verified=False,source="synthetic JS fixture"),indent=2))
    print(adb("install","-r",a.apk),flush=True)
    assert adb("shell","pm","clear",PACKAGE)=="Success"
    # Seed the same settings value a user would enter, without rebuilding the APK.
    xml='<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><string name="local_source">http://10.0.2.2:8877/config.json</string></map>'
    import shlex
    cmd="mkdir -p shared_prefs; printf %s "+shlex.quote(xml)+" >shared_prefs/tvx.xml"
    adb("shell","run-as "+PACKAGE+" sh -c "+shlex.quote(cmd))
    assert "config.json" in adb("shell","run-as",PACKAGE,"cat","shared_prefs/tvx.xml")
    adb("logcat","-c")
    keys(82)
    adb("shell","am","start","-n",MAIN)
    wait_for(lambda:visible("测试影视 8"),"local config/JS home failed",timeout=120)
    focus("测试影视 1")
    shot(out,"01-home")
    record("on-device config, JS Spider home and D-pad 4x2 UI")
    home=memory(out,"home")
    select("电影")
    wait_for(lambda:visible("测试影视 4"),"movie category failed")
    record("on-device category")
    select("首页")
    wait_for(lambda:visible("测试影视 2"),"home reload failed")
    select("测试影视 1")
    wait_for(lambda:visible("▶ 播放"),"local detail failed")
    shot(out,"02-detail")
    select("加入收藏")
    wait_for(lambda:visible("取消收藏"),"favorite failed")
    select("▶ 播放")
    rendered("mp4",0)
    shot(out,"03-mp4")
    playing=memory(out,"playing")
    keys(23)
    wait_for(lambda:visible("已暂停"),"pause failed")
    keys(22)
    wait_for(lambda:count("seek-complete")>0,"forward seek failed")
    before=count("seek-complete")
    keys(21)
    wait_for(lambda:count("seek-complete")>before,"backward seek failed")
    keys(23)
    keys(4)
    wait_for(lambda:count("released")>0,"release failed")
    keys(4)
    record("local detail, MP4 IJK frame, remote pause/seek and release")
    select("测试影视 2")
    wait_for(lambda:visible("选集"),"episode detail failed")
    select("选集")
    wait_for(lambda:visible("第2集"),"episode list failed")
    keys(20,23)
    rendered("hls",0)
    shot(out,"04-hls-fallback")
    keys(3)
    wait_for(lambda:count("released")>=2,"background release failed")
    adb("shell","am","start","-n",MAIN)
    time.sleep(2)
    if not visible("选集"):keys(4)
    wait_for(lambda:visible("选集"),"detail resume failed")
    keys(4)
    record("local episode selection, failed MP4, actual HLS fallback and background release")
    select("搜索")
    wait_for(lambda:visible("搜索片名"),"search keyboard failed")
    select("1")
    select("搜索")
    wait_for(lambda:visible("测试影视 1"),"local JS search failed")
    shot(out,"05-search")
    keys(4)
    select("历史")
    wait_for(lambda:visible("测试影视 1"),"history missing")
    select("收藏")
    wait_for(lambda:visible("测试影视 1"),"favorite missing")
    record("local search, history and favorites")
    before=count("first-frame hls")
    select("直播")
    rendered("hls",before)
    shot(out,"06-live")
    def last():
        import re
        raw=adb("shell","run-as",PACKAGE,"cat","shared_prefs/tvx.xml")
        m=re.search(r'<string name="last_channel">([^<]+)</string>',raw)
        return m.group(1) if m else ""
    original=last()
    assert original
    before=count("first-frame hls")
    keys(20)
    rendered("hls",before)
    assert last()!=original
    before=count("first-frame hls")
    keys(19)
    rendered("hls",before)
    assert last()==original
    keys(4)
    wait_for(lambda:visible("CCTV-1"),"live back failed")
    record("local live config, actual HLS first frame and both switch directions")
    after=memory(out,"after")
    (out/"playback.log").write_text(events())
    record("PSS sampled",home_kib=home,playing_kib=playing,after_kib=after)

if __name__=="__main__":
    try:main()
    finally:
        if "--output" in sys.argv:
            d=Path(sys.argv[sys.argv.index("--output")+1])
            d.mkdir(parents=True,exist_ok=True)
            (d/"checks.json").write_text(json.dumps(CHECKS,ensure_ascii=False,indent=2))
