"""Resolve official open-film metadata via PeerTube, using a GitHub-hosted registry."""
import argparse
import json
import re
from pathlib import Path
from urllib.parse import urljoin,urlsplit
from urllib.request import Request,urlopen
import github_config
import tvx

REPO="huangenxu-prog/TVX"
PATH="sources/blender.json"
ORIGIN="https://video.blender.org"

def validate(config):
    if config.get("version")!=1 or config.get("provider")!=ORIGIN or config.get("source")!="blender_official":
        raise ValueError("unsupported registry")
    films=config["films"]
    if not isinstance(films,list) or not 1<=len(films)<=50:
        raise ValueError("invalid registry size")
    seen=set()
    for film in films:
        if not re.fullmatch(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}",film["uuid"]):
            raise ValueError("invalid video UUID")
        if not all(isinstance(film[k],str) and film[k] for k in ("id","title","identity","year")) or film["id"] in seen:
            raise ValueError("invalid or duplicate film")
        seen.add(film["id"])

def fetch_video(uuid):
    req=Request(ORIGIN+"/api/v1/videos/"+uuid,headers={"User-Agent":"TVX/1.0","Accept":"application/json"})
    with urlopen(req,timeout=15) as res:
        data=res.read(tvx.LIMIT+1)
    if len(data)>tvx.LIMIT:
        raise ValueError("response too large")
    return json.loads(data)

def resolve(film,fetcher=fetch_video):
    data=fetcher(film["uuid"])
    if data.get("uuid")!=film["uuid"] or data.get("name","").casefold()!=film["title"].casefold():
        # Titles may contain additional publisher text; require ID regardless and allow
        # title variations only when the registered title is present.
        if data.get("uuid")!=film["uuid"] or film["title"].casefold() not in data.get("name","").casefold():
            raise ValueError("video identity mismatch")
    candidates=[]
    for f in data.get("files",[]):
        url=f.get("fileUrl") or ""
        height=int((f.get("resolution") or {}).get("id",0))
        if 0<height<=720 and int(f.get("width") or 0)<=1280 and urlsplit(url).scheme=="https" and urlsplit(url).path.lower().endswith(".mp4"):
            candidates.append((height,tvx.media_url(url)))
    if not candidates:
        raise ValueError("no compatible direct MP4")
    selected=sorted(set(candidates),reverse=True)[:2]
    pic=data.get("thumbnailPath") or ""
    return dict(id=film["id"],identity=film["identity"],title=film["title"],year=film["year"],
                kind="movie",aliases=film.get("aliases",[]),picture=urljoin(ORIGIN,pic) if pic else "",
                description="© Blender Foundation | CC BY 3.0 | https://creativecommons.org/licenses/by/3.0/ | "+ORIGIN+"/w/"+film["uuid"],
                episodes=[dict(name="正片",url=url,priority=i) for i,(_,url) in enumerate(selected)])

def run(cache,ref="main"):
    config,mode=github_config.cached(REPO,PATH,ref,cache,validate)
    print("CONFIG",mode,flush=True)
    rows=[]
    for film in config["films"]:
        row=resolve(film)
        rows.append(row)
        print("RESOLVE_OK",film["id"],row["episodes"][0]["url"],flush=True)
    count=tvx.refresh(config["source"],rows,10)
    print("CATALOG_SYNC_OK",count,flush=True)

if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("--cache",type=Path,required=True)
    p.add_argument("--ref",default="main")
    a=p.parse_args()
    run(a.cache,a.ref)
