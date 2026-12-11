"""Bounded, opt-in Internet Archive public-domain film catalog pilot."""
import argparse
import json
import re
from urllib.parse import quote,urlencode,urlsplit
from urllib.request import Request,urlopen
import tvx

ORIGIN="https://archive.org"
LICENSES={"creativecommons.org/licenses/publicdomain","creativecommons.org/publicdomain/zero/1.0",
          "creativecommons.org/publicdomain/mark/1.0"}
QUERY='collection:prelinger AND mediatype:movies AND licenseurl:*publicdomain*'

def is_public_domain(value):
    if not isinstance(value,str):
        return False
    u=urlsplit(value)
    return u.scheme in ("http","https") and not u.username and not u.password and not u.port and not u.query and not u.fragment and u.hostname in ("creativecommons.org","www.creativecommons.org") and ("creativecommons.org"+u.path.rstrip("/")) in LICENSES

def request_json(url):
    req=Request(url,headers={"User-Agent":"TVX/1.0","Accept":"application/json"})
    with urlopen(req,timeout=12) as response:
        data=response.read(tvx.LIMIT+1)
    if len(data)>tvx.LIMIT:
        raise ValueError("response too large")
    return json.loads(data)

def identifier(value):
    if not isinstance(value,str) or not re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}",value) or ".." in value:
        raise ValueError("invalid archive identifier")
    return value

def convert(doc,item_id):
    m=doc["metadata"]
    if m.get("identifier")!=item_id or m.get("mediatype")!="movies" or not is_public_domain(m.get("licenseurl")):
        return None
    collections=m.get("collection",[])
    if isinstance(collections,str): collections=[collections]
    if "prelinger" not in collections:
        return None
    if str(m.get("access-restricted-item","false")).lower() not in ("false","0",""):
        return None
    candidates=[]
    for f in doc.get("files",[]):
        name=f.get("name","")
        if not isinstance(name,str) or not name.lower().endswith(".mp4") or any(p in ("",".","..") for p in name.split("/")):
            continue
        if str(f.get("private","false")).lower() not in ("false","0",""):
            continue
        if f.get("format") not in ("h.264","MPEG4","512Kb MPEG4","256Kb MPEG4"):
            continue
        try:
            size=int(f.get("size",0))
            width=int(f.get("width",0))
        except (ValueError,TypeError):
            continue
        if size<=0 or width>1280:
            continue
        candidates.append((width==0,abs(854-width) if width else 0,size,name))
    if not candidates:
        return None
    name=min(candidates)[-1]
    base=ORIGIN+"/details/"+quote(item_id,safe="")
    return dict(id=item_id,identity="archive:"+item_id,title=str(m.get("title") or item_id),
                kind="movie",year=str(m.get("year") or ""),picture=ORIGIN+"/services/img/"+quote(item_id,safe=""),
                description="Prelinger Archives | Public domain metadata: "+m["licenseurl"]+" | "+base,
                episodes=[dict(name="正片",url=ORIGIN+"/download/"+quote(item_id,safe="")+"/"+quote(name,safe="/"))])

def snapshot(limit=12,fetch=request_json):
    if not 1<=limit<=30:
        raise ValueError("pilot limit 1-30")
    params=[("q",QUERY),("fl[]","identifier"),("rows",str(limit)),("page","1"),
            ("sort[]","identifier asc"),("output","json")]
    result=fetch(ORIGIN+"/advancedsearch.php?"+urlencode(params))["response"]
    docs=result["docs"]
    expected=min(limit,int(result["numFound"]))
    if len(docs)!=expected or not docs:
        raise ValueError("incomplete search response")
    rows=[]
    seen=set()
    for doc in docs:
        item_id=identifier(doc["identifier"])
        if item_id in seen:
            raise ValueError("duplicate item")
        seen.add(item_id)
        row=convert(fetch(ORIGIN+"/metadata/"+quote(item_id,safe="")),item_id)
        if row:
            rows.append(row)
    if not rows:
        raise ValueError("no eligible MP4 in sample")
    return rows

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--limit",type=int,default=12)
    p.add_argument("--publish",action="store_true",help="publish bounded pilot snapshot to TVX_DB")
    a=p.parse_args()
    rows=snapshot(a.limit)
    print("ARCHIVE_SAMPLE",len(rows),flush=True)
    for row in rows:
        print("FILM",row["id"],row["title"],flush=True)
    if a.publish:
        print("ARCHIVE_SYNC_OK",tvx.refresh("archive_prelinger_pilot",rows,30),flush=True)

if __name__=="__main__":
    main()
