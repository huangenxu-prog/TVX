"""T4 catalog snapshots and on-demand authorized playback; no video relay."""
import hashlib
import json
import os
import re
from contextlib import closing
from pathlib import Path
import tvx
from t4_adapter import T4Client
from spider_adapter import SpiderClient

def provider_client(source):
    return SpiderClient(source) if source.get('format') == 'spider' else T4Client(source)

def schema(db):
    db.execute("""CREATE TABLE IF NOT EXISTS t4_offers(
        item TEXT NOT NULL REFERENCES items(id),
        source TEXT NOT NULL, episode TEXT NOT NULL, flag TEXT NOT NULL,
        token TEXT NOT NULL, priority INTEGER NOT NULL,
        PRIMARY KEY(item,source,episode,flag,token))""")
    db.execute("CREATE INDEX IF NOT EXISTS t4_item ON t4_offers(item,priority)")

def source_config():
    path=Path(os.getenv("TVX_SOURCES","/var/lib/tvx/sources.local.json"))
    if not path.exists():
        return {}
    config=json.loads(path.read_text(encoding="utf-8"))
    sources={}
    for s in config["sources"]:
        if s.get("format") in ("t4","spider") and s.get("authorized") is True:
            if s["id"] in sources:
                raise ValueError("duplicate T4 source")
            sources[s["id"]]=s
    return sources

def ingest(s,client=None):
    if s.get("authorized") is not True or not re.fullmatch(r"[A-Za-z0-9_-]{1,64}",s["id"]):
        raise ValueError("invalid or unapproved source")
    client=client or provider_client(s)
    source=s["id"]
    limit=int(s.get("limit",24))
    if not 1<=limit<=50:
        raise ValueError("pilot limit 1-50")
    kinds=s["kinds"]
    if not kinds or len(kinds)>8 or any(k not in tvx.CATEGORIES for k in kinds.values()):
        raise ValueError("invalid category mapping")
    prepared=[]
    seen=set()
    # Bounded configured first-page catalog, not an exhaustive provider crawl.
    for category,kind in kinds.items():
        for summary in client.category(category)[:limit]:
            local_id=str(summary["vod_id"])
            if not local_id or local_id in seen:
                continue
            seen.add(local_id)
            d=client.detail(local_id)
            title=str(d["vod_name"]).strip()
            if not title:
                raise ValueError("missing title")
            identity=s.get("identities",{}).get(local_id,{})
            year=str(d.get("vod_year") or "").strip()
            season=str(identity.get("season",""))
            canonical=str(identity.get("id",""))
            key=["canonical",kind,year,season,tvx.normalize(canonical)] if canonical else ["local",source,local_id,kind,year,season]
            if identity.get("edition"):
                key.append(tvx.normalize(identity["edition"]))
            item=hashlib.sha256(json.dumps(key,ensure_ascii=False).encode()).hexdigest()[:32]
            episodes=client.episodes(d)
            if not episodes:
                raise ValueError("empty episode list")
            offers=[(item,source,e["name"],e["flag"],e["play_id"],int(s.get("priority",100))) for e in episodes]
            prepared.append(((item,title,kind,year,season,canonical,str(d.get("vod_pic") or ""),str(d.get("vod_content") or "")),offers))
    if not prepared:
        raise ValueError("empty T4 snapshot")
    with closing(tvx.connect()) as db,db:
        db.execute("DELETE FROM t4_offers WHERE source=?",(source,))
        for item,offers in prepared:
            db.execute("""INSERT INTO items VALUES(?,?,?,?,?,?,?,?)
                ON CONFLICT(id) DO UPDATE SET title=excluded.title,
                picture=CASE WHEN items.picture='' THEN excluded.picture ELSE items.picture END,
                description=CASE WHEN items.description='' THEN excluded.description ELSE items.description END""",item)
            db.executemany("INSERT OR IGNORE INTO t4_offers VALUES(?,?,?,?,?,?)",offers)
        db.execute("""DELETE FROM items WHERE NOT EXISTS(SELECT 1 FROM offers WHERE offers.item=items.id)
                    AND NOT EXISTS(SELECT 1 FROM t4_offers WHERE t4_offers.item=items.id)""")
    return len(prepared)

def episodes(item):
    with closing(tvx.connect()) as db:
        names = db.execute("SELECT DISTINCT episode FROM admitted WHERE item=? AND mode!='live' ORDER BY episode",(item,))
        return sorted((r[0] for r in names),key=lambda n: [
            (0,int(x)) if x.isdecimal() and len(x)<16 else (1,x.casefold()) for x in re.split(r'(\d+)',n)])

def resolve(item,episode=None,sources=None,client_factory=provider_client):
    sources=source_config() if sources is None else sources
    with closing(tvx.connect()) as db:
        rows=[dict(r) for r in db.execute("SELECT * FROM t4_offers WHERE item=? ORDER BY priority,source,flag,token",(item,))]
    if not rows:
        return [],False
    if episode is None:
        names=episodes(item)
        if len(names)!=1:
            raise ValueError("episode required")
        episode=names[0]
    matching=[r for r in rows if r["episode"]==episode]
    attempts=0
    for r in matching:
        source=sources.get(r["source"])
        if not source:
            continue
        if attempts>=2:
            break
        attempts+=1
        try:
            out=client_factory(source).play(r["flag"],r["token"])
            return [dict(out,item=item,source=r["source"],episode=episode,priority=r["priority"])],True
        except Exception:
            continue
    return [],bool(matching)
