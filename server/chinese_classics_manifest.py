"""One-shot curated Chinese public-domain film manifest; no new resolver or video proxy."""
import json
import sys
from pathlib import Path
from urllib.parse import urlencode,quote,urlsplit
from urllib.request import Request,urlopen

FILMS=[
 ("orphan1929","雪中孤雏","1929","An Orphan - 雪中孤雏.webm"),
 ("peach1934","桃李劫","1934","桃李劫.webm"),
 ("children1935","风云儿女","1935","Children of Troubled Times.webm"),
]
UA="TVX/1.0 (personal open-film catalog; https://github.com/huangenxu-prog/TVX)"
def resolve(film):
    key,title,year,name=film
    page="https://commons.wikimedia.org/wiki/File:"+quote(name.replace(" ","_"),safe="")
    q=urlencode({"action":"query","format":"json","formatversion":2,"prop":"videoinfo",
                 "viprop":"url|derivatives","viurlwidth":320,"titles":"File:"+name})
    with urlopen(Request("https://commons.wikimedia.org/w/api.php?"+q,headers={"User-Agent":UA}),timeout=12) as res:
        doc=json.loads(res.read(2*1024*1024))
    v=doc["query"]["pages"][0]["videoinfo"][0]
    candidates=[]
    for d in v.get("derivatives",[]):
        url=d.get("src","")
        p=urlsplit(url)
        if p.scheme=="https" and p.hostname=="upload.wikimedia.org" and (p.path.endswith(".mpeg4.mov") or ("avc1" in d.get("type","") and p.path.endswith(".mp4"))):
            candidates.append(url)
    if not candidates:
        raise ValueError("no suitable MPEG-4 derivative")
    url=candidates[0]
    with urlopen(Request(url,headers={"User-Agent":UA,"Range":"bytes=0-1023"}),timeout=12) as res:
        if res.status!=206 or not res.headers.get("Content-Type","").startswith("video/"):
            raise ValueError("media range unavailable")
        if not res.read(1024):
            raise ValueError("empty media")
    return dict(id=key,identity="commons:"+key,title=title,kind="movie",year=year,
                picture=v.get("thumburl",""),description="公有领域（以来源文件页的具体版本及地区说明为准） | "+page,
                episodes=[dict(name="正片",url=url)])

def main():
    rows=[]
    for film in FILMS:
        try:
            rows.append(resolve(film))
            print("SOURCE_OK",film[1],flush=True)
        except Exception as e:
            print("SOURCE_FAILED",film[1],type(e).__name__,str(e)[:180],flush=True)
    if len(rows)!=len(FILMS):
        print("Incomplete snapshot; no manifest written.",file=sys.stderr)
        return 1
    path=Path(sys.argv[1])
    tmp=path.with_suffix(".tmp")
    tmp.write_text(json.dumps({"items":rows},ensure_ascii=False,indent=2),encoding="utf-8")
    tmp.replace(path)
    print("TVX_CHINESE_CLASSICS_READY",len(rows),flush=True)
    return 0

if __name__=="__main__":
    sys.exit(main())
