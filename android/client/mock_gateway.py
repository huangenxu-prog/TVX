"""Local development fixture only. Not a production resolver or source."""
import json
import re
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit, parse_qs
from pathlib import Path

KINDS=("movie","series","show")
ITEMS=[dict(id="fixture-"+str(i),title="测试影视 "+str(i),kind=KINDS[(i-1)%3],
            year="2026",season="",picture="",description="本地开发测试素材，非真实影视。")
       for i in range(1,25)]

CHANNELS=[
    dict(id="fixture-live-2",name="测试电影频道",logo=""),
    dict(id="fixture-live",name="CCTV-1",logo=""),
    dict(id="fixture-live-3",name="测试体育频道",logo=""),
    dict(id="fixture-live-4",name="测试剧场频道",logo=""),
    dict(id="fixture-live-5",name="测试纪录频道",logo=""),
    dict(id="fixture-live-6",name="测试综合频道",logo=""),
]

class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        p=urlsplit(self.path)
        q=parse_qs(p.query)
        get=lambda k,d="":q.get(k,[d])[0]
        item=next((x for x in ITEMS if x["id"]==get("id")),None)
        base=self.server.media_base.rstrip("/")
        def with_art(row, field="picture"):
            number=int(row["id"].rsplit("-",1)[-1]) if row["id"].rsplit("-",1)[-1].isdigit() else 1
            return dict(row,**{field:base+f"/poster-{(number-1)%8+1}.png"})
        if p.path=="/v1/catalog":
            rows=[x for x in ITEMS if (not get("kind") or x["kind"]==get("kind")) and get("q").casefold() in x["title"].casefold()]
            page=max(1,int(get("pg","1")))
            return self.reply(dict(total=len(rows),page=page,items=[with_art(row) for row in rows[(page-1)*24:page*24]]))
        if p.path=="/health": return self.reply(dict(status="ok",items=len(ITEMS)))
        if p.path=="/v1/detail" and item:
            if item["id"]=="fixture-5":
                return self.reply(dict(error="fixture unavailable"),503)
            return self.reply(dict(item=with_art(item)))
        if p.path=="/v1/episodes" and item: return self.reply(dict(episodes=["正片"] if item["kind"]=="movie" else ["第1集","第2集"]))
        if p.path=="/v1/live":
            return self.reply(dict(channels=[with_art(row,"logo") for row in CHANNELS]))
        channel=next((x for x in CHANNELS if x["id"]==get("id")),None)
        if (p.path=="/v1/play" and item) or (p.path=="/v1/live/play" and channel):
            failed=set(get("failed_offer_ids").split(","))
            plan=[("fixture-mp4","mp4","/fixture.mp4"),("fixture-hls","hls","/fixture.m3u8")]
            if channel:
                plan=[plan[1]]
            elif item["id"]=="fixture-2":
                # Force the client to send failed_offer_ids to resolve the HLS backup.
                plan=[("missing","mp4","/missing.mp4")] if "missing" not in failed else [plan[1]]
            elif item["id"]=="fixture-3":
                plan=[(f"missing-{n}","mp4",f"/missing-{n}.mp4") for n in range(5)]
            elif item["id"]=="fixture-4":
                plan=[("timeout","mp4","/timeout.mp4"),plan[1]]
            offers=[dict(offer_id=key,url=base+suffix,format=fmt,headers={},priority=i)
                    for i,(key,fmt,suffix) in enumerate(plan) if key not in failed]
            return self.reply(dict(offers=offers),200 if offers else 404)
        if p.path=="/timeout.mp4":
            # Keep TCP reads alive without completing HTTP headers or delivering
            # a media frame. A silent socket hits IJK rw_timeout before the
            # client's 20-second first-frame watchdog can be exercised.
            try:
                self.wfile.write(b"HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nX-Fixture-Stall: ")
                self.wfile.flush()
                for _ in range(30):
                    time.sleep(1)
                    self.wfile.write(b"x")
                    self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError):
                pass
            self.close_connection=True
            return
        if re.fullmatch(r"/(?:fixture(?:\.mp4|\.m3u8|\d+\.ts)|poster-[1-8]\.png)",p.path):
            f=self.server.media_dir/p.path[1:]
            if f.is_file():
                data=f.read_bytes()
                start,end=0,len(data)-1
                requested=self.headers.get("Range")
                if requested:
                    m=re.fullmatch(r"bytes=(\d+)-(\d*)",requested)
                    if not m or int(m[1])>=len(data) or (m[2] and int(m[2])<int(m[1])):
                        self.send_response(416);self.send_header("Content-Range",f"bytes */{len(data)}");self.end_headers();return
                    start=int(m[1]);end=min(end,int(m[2])) if m[2] else end
                self.send_response(206 if requested else 200)
                self.send_header("Content-Type",{"mp4":"video/mp4","m3u8":"application/vnd.apple.mpegurl","ts":"video/mp2t","png":"image/png"}[f.suffix[1:]])
                self.send_header("Accept-Ranges","bytes")
                if requested:self.send_header("Content-Range",f"bytes {start}-{end}/{len(data)}")
                self.send_header("Content-Length",str(end-start+1));self.end_headers();self.wfile.write(data[start:end+1]);return
        return self.reply(dict(error="not found"),404)
    def reply(self,obj,status=200):
        body=json.dumps(obj,ensure_ascii=False).encode()
        self.send_response(status);self.send_header("Content-Type","application/json; charset=utf-8")
        self.send_header("Content-Length",str(len(body)));self.end_headers();self.wfile.write(body)

def make_server(host,port,media_base,media_dir):
    s=ThreadingHTTPServer((host,port),Handler);s.media_base=media_base;s.media_dir=Path(media_dir);return s

if __name__=="__main__":
    import argparse
    p=argparse.ArgumentParser()
    p.add_argument("--host",default="127.0.0.1");p.add_argument("--port",type=int,default=8877)
    p.add_argument("--media-base",default="http://127.0.0.1:8877");p.add_argument("--media-dir",default=".")
    a=p.parse_args();make_server(a.host,a.port,a.media_base,a.media_dir).serve_forever()
