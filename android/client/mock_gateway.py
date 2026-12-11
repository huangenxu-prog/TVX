"""Local development fixture only. Not a production resolver or source."""
import json
import re
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit, parse_qs
from pathlib import Path

KINDS=("movie","series","show")
ITEMS=[dict(id="fixture-"+str(i),title="测试影视 "+str(i),kind=KINDS[(i-1)%3],
            year="2026",season="",picture="",description="本地开发测试素材，非真实影视。")
       for i in range(1,25)]

class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        p=urlsplit(self.path)
        q=parse_qs(p.query)
        get=lambda k,d="":q.get(k,[d])[0]
        item=next((x for x in ITEMS if x["id"]==get("id")),None)
        if p.path=="/v1/catalog":
            rows=[x for x in ITEMS if (not get("kind") or x["kind"]==get("kind")) and get("q").casefold() in x["title"].casefold()]
            page=max(1,int(get("pg","1")))
            return self.reply(dict(total=len(rows),page=page,items=rows[(page-1)*24:page*24]))
        if p.path=="/health": return self.reply(dict(status="ok",items=len(ITEMS)))
        if p.path=="/v1/detail" and item: return self.reply(dict(item=item))
        if p.path=="/v1/episodes" and item: return self.reply(dict(episodes=["正片"] if item["kind"]=="movie" else ["第1集","第2集"]))
        if p.path=="/v1/live":return self.reply(dict(channels=[dict(id="fixture-live",name="测试频道（非真实直播）",logo="")]))
        if (p.path=="/v1/play" and item) or (p.path=="/v1/live/play" and get("id")=="fixture-live"):
            failed=set(get("failed_offer_ids").split(","))
            base=self.server.media_base.rstrip("/")
            offers=[dict(offer_id="fixture-"+fmt,url=base+suffix,format=fmt,headers={},priority=i)
                    for i,(fmt,suffix) in enumerate([("mp4","/fixture.mp4"),("hls","/fixture.m3u8")]) if "fixture-"+fmt not in failed]
            return self.reply(dict(offers=offers),200 if offers else 404)
        if p.path in ("/fixture.mp4","/fixture.m3u8") or (p.path.startswith("/fixture") and p.path.endswith(".ts") and "/" not in p.path[1:]):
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
                self.send_header("Content-Type",{"mp4":"video/mp4","m3u8":"application/vnd.apple.mpegurl","ts":"video/mp2t"}[f.suffix[1:]])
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
