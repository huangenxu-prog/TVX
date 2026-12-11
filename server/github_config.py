"""Fetch approved GitHub JSON configs through Contents API, with atomic last-good cache."""
import base64
import json
import os
import re
import tempfile
from pathlib import Path
from urllib.parse import quote, urlencode
from urllib.request import Request, urlopen
import tvx

def fetch(repo, path, ref="main", opener=urlopen):
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+",repo):
        raise ValueError("invalid repository")
    if not path or any(p in ("",".","..") for p in path.split("/")):
        raise ValueError("invalid path")
    url = "https://api.github.com/repos/"+repo+"/contents/"+quote(path,safe="/")+"?"+urlencode({"ref":ref})
    headers={"Accept":"application/vnd.github+json","User-Agent":"TVX/1.0",
             "X-GitHub-Api-Version":"2022-11-28"}
    with opener(Request(url,headers=headers),timeout=15) as response:
        raw=response.read(2*tvx.LIMIT+1)
    if len(raw)>2*tvx.LIMIT:
        raise ValueError("response too large")
    doc=json.loads(raw)
    if doc.get("type")!="file" or doc.get("encoding")!="base64":
        raise ValueError("expected inline GitHub file")
    data=base64.b64decode("".join(doc["content"].split()),validate=True)
    if len(data)>tvx.LIMIT or len(data)!=doc["size"]:
        raise ValueError("invalid file size")
    config=json.loads(data)
    if not isinstance(config,dict):
        raise ValueError("expected JSON object")
    return config

def cached(repo,path,ref,cache,validate,fetcher=fetch):
    cache=Path(cache)
    try:
        obj=fetcher(repo,path,ref)
        validate(obj)
        cache.parent.mkdir(parents=True,exist_ok=True)
        fd,name=tempfile.mkstemp(dir=cache.parent,prefix=".tvx-")
        try:
            with os.fdopen(fd,"w",encoding="utf-8") as f:
                json.dump(obj,f,ensure_ascii=False)
                f.flush()
                os.fsync(f.fileno())
            os.replace(name,cache)
        finally:
            if os.path.exists(name):
                os.unlink(name)
        return obj,"fresh"
    except Exception:
        with cache.open(encoding="utf-8") as f:
            obj=json.load(f)
        validate(obj)
        return obj,"cached"
