"""TVX catalog gateway: standard library only; media is never proxied."""
import hashlib
import json
import os
import re
import sqlite3
import unicodedata
from contextlib import closing
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit
from urllib.request import urlopen

DB = os.getenv("TVX_DB", "tvx.sqlite3")
CATEGORIES = {"movie": "电影", "series": "电视剧", "show": "综艺", "animation": "动漫"}
LIMIT = 8 * 1024 * 1024
PAGE = 24

def normalize(value):
    return " ".join(unicodedata.normalize("NFKC", str(value)).casefold().split())

def connect():
    db = sqlite3.connect(DB, timeout=10)
    db.row_factory = sqlite3.Row
    db.execute("PRAGMA foreign_keys=ON")
    db.execute("PRAGMA journal_mode=WAL")
    db.executescript("""
    CREATE TABLE IF NOT EXISTS items (
      id TEXT PRIMARY KEY, title TEXT NOT NULL, kind TEXT NOT NULL,
      year TEXT NOT NULL, season TEXT NOT NULL, identity TEXT NOT NULL,
      picture TEXT NOT NULL, description TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS offers (
      item TEXT NOT NULL REFERENCES items(id), source TEXT NOT NULL,
      episode TEXT NOT NULL, url TEXT NOT NULL, priority INTEGER NOT NULL,
      PRIMARY KEY(item,source,episode,url)
    );
    CREATE INDEX IF NOT EXISTS offers_item ON offers(item,priority);
    CREATE INDEX IF NOT EXISTS items_kind ON items(kind,title);
    """)
    from t4_catalog import schema
    schema(db)
    import lines
    lines.schema(db)
    return db

def media_url(value):
    u = urlsplit(value)
    if u.scheme not in ("http", "https") or not u.hostname or u.username is not None or u.password is not None or u.port == 0 or any(c.isspace() for c in value):
        raise ValueError("expected HTTP(S) media URL")
    if any(x in value for x in ("$", "#", "\n", "\r")):
        raise ValueError("URL incompatible with TVBox serialization")
    return value

def load_manifest(location):
    if location.startswith("https://"):
        with urlopen(location, timeout=15) as stream:
            data = stream.read(LIMIT + 1)
    else:
        with open(location, "rb") as stream:
            data = stream.read(LIMIT + 1)
    if len(data) > LIMIT:
        raise ValueError("manifest exceeds limit")
    obj = json.loads(data)
    if not isinstance(obj, dict) or not isinstance(obj.get("items"), list):
        raise ValueError("invalid manifest")
    return obj["items"]

def refresh(source, rows, priority=100):
    """Validate full source snapshot before transaction; failures retain old snapshot."""
    if not re.fullmatch(r"[A-Za-z0-9_-]{1,64}", source):
        raise ValueError("invalid source id")
    if not rows:
        raise ValueError("empty snapshot; previous catalog retained")
    prepared = []
    aliases = []
    for row in rows:
        title = str(row["title"]).strip()
        kind = row["kind"]
        year = str(row.get("year", "")).strip()
        season = str(row.get("season", "")).strip()
        identity = str(row.get("identity", "")).strip()
        local_id = str(row.get("id", "")).strip()
        if not title or kind not in CATEGORIES or not local_id:
            raise ValueError("title, kind and source-local id required")
        # Merge only explicit shared canonical IDs. Otherwise preserve distinct editions.
        key = ["canonical", kind, year, season, normalize(identity)] if identity else [
            "local", source, local_id, kind, year, season
        ]
        if row.get("edition"):
            key.append(normalize(row["edition"]))
        item = hashlib.sha256(json.dumps(key, ensure_ascii=False).encode()).hexdigest()[:32]
        if not isinstance(row.get("aliases",[]),list):
            raise ValueError("aliases must be a list")
        aliases.extend((item,source,normalize(a)) for a in row.get("aliases",[]) if normalize(a))
        episodes = row["episodes"]
        if not isinstance(episodes, list) or not episodes:
            raise ValueError("episodes required")
        offers = []
        metadata = []
        for ep in episodes:
            name = str(ep["name"]).strip()
            if not name or any(x in name for x in "$#\r\n"):
                raise ValueError("invalid episode name")
            offers.append((item, source, name, media_url(ep["url"]), int(priority)+int(ep.get("priority",0))))
            import lines
            doc = lines.media(ep["url"],ep)
            metadata.append((*offers[-1][:4],json.dumps(dict(lines.options(doc),format=doc["format"]),sort_keys=True)))
        prepared.append(((item,title,kind,year,season,identity,str(row.get("picture","")),
                          str(row.get("description",""))), offers, metadata))
    with closing(connect()) as db, db:
        db.execute("DELETE FROM aliases WHERE source=?", (source,))
        db.execute("DELETE FROM offers WHERE source=?", (source,))
        for item, offers, metadata in prepared:
            db.execute("""INSERT INTO items VALUES(?,?,?,?,?,?,?,?)
                ON CONFLICT(id) DO UPDATE SET title=excluded.title,
                picture=CASE WHEN items.picture='' THEN excluded.picture ELSE items.picture END,
                description=CASE WHEN items.description='' THEN excluded.description ELSE items.description END""", item)
            db.executemany("INSERT OR IGNORE INTO offers VALUES(?,?,?,?,?)", offers)
            db.executemany("INSERT OR REPLACE INTO media_options VALUES(?,?,?,?,?)", metadata)
        db.executemany("INSERT OR IGNORE INTO aliases VALUES(?,?,?)",aliases)
        db.execute("DELETE FROM items WHERE NOT EXISTS (SELECT 1 FROM offers WHERE offers.item=items.id) AND NOT EXISTS (SELECT 1 FROM t4_offers WHERE t4_offers.item=items.id)")
    return len(prepared)

def catalog(kind="", query="", page=1, ids=None, direct_only=False):
    where, args = ["1=1"], []
    if direct_only:
        where.append("EXISTS (SELECT 1 FROM admitted WHERE admitted.item=items.id AND mode='direct')")
    if os.getenv("TVX_VERIFIED_ONLY")=="1":
        where.append("EXISTS (SELECT 1 FROM admitted WHERE item=items.id AND mode!='live')")
    if kind:
        where.append("kind=?")
        args.append(kind)
    if query:
        where.append("""(instr(lower(title), lower(?))>0 OR EXISTS
            (SELECT 1 FROM aliases WHERE item=items.id AND instr(alias,?)>0))""")
        args.extend((query,normalize(query)))
    if ids is not None:
        ids = ids[:100]
        if not ids:
            return 0, []
        where.append("id IN (" + ",".join("?" for _ in ids) + ")")
        args.extend(ids)
    clause = " AND ".join(where)
    with closing(connect()) as db:
        count = db.execute("SELECT count(*) FROM items WHERE "+clause, args).fetchone()[0]
        rows = db.execute("SELECT * FROM items WHERE "+clause+" ORDER BY title,id LIMIT ? OFFSET ?",
                          [*args, PAGE if ids is None else 100, (page-1)*PAGE]).fetchall()
        return count, [dict(row) for row in rows]

def offers_for(item, episode=None):
    sql, args = "SELECT item,source,episode,url,priority FROM admitted WHERE mode='direct' AND item=?", [item]
    if episode is not None:
        sql += " AND episode=?"
        args.append(episode)
    with closing(connect()) as db:
        return [dict(r) for r in db.execute(sql+" ORDER BY priority,source,episode,url", args)]

def vod(row, detail=False):
    out = {"vod_id":row["id"],"vod_name":row["title"],"vod_pic":row["picture"],
           "vod_year":row["year"],"type_name":CATEGORIES[row["kind"]],"vod_remarks":"",
           "vod_content":row["description"]}
    if detail:
        groups = {}
        for o in offers_for(row["id"]):
            groups.setdefault(o["source"], []).append(o["episode"]+"$"+o["url"])
        out["vod_play_from"] = "$$$".join(groups)
        out["vod_play_url"] = "$$$".join("#".join(v) for v in groups.values())
    return out

class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        p = urlsplit(self.path)
        q = parse_qs(p.query)
        get = lambda k, default="": q.get(k,[default])[0]
        try:
            page = max(1, min(100000, int(get("pg","1"))))
            if p.path == "/health":
                count, _ = catalog()
                result = {"status":"ok","items":count}
            elif p.path == "/v1/catalog":
                count, rows = catalog(get("kind"),get("q"),page)
                result = {"total":count,"page":page,"items":rows}
            elif p.path == "/v1/detail":
                _,rows = catalog(ids=[get("id")])
                if not rows:
                    return self.send_json({"error":"unknown item"},404)
                result={"item":rows[0]}
            elif p.path == "/v1/live":
                import lines
                result={"channels":lines.channels()}
            elif p.path == "/v1/episodes":
                from t4_catalog import episodes
                result = {"episodes":episodes(get("id"))}
            elif p.path in ("/v1/play","/v1/live/play"):
                import lines
                live=p.path=="/v1/live/play"
                rows,status=lines.play(get("id"),"" if live else get("episode"),live,
                                       get("failed_offer_ids"),get("resolver")=="t4")
                return self.send_json({"offers":rows},status)
            elif p.path in ("/vod","/api.php/provide/vod/","/api.php/provide/vod"):
                ids = get("ids").split(",") if get("ids") else None
                count, rows = catalog(get("t"),get("wd") or get("key"),page,ids,direct_only=True)
                result = {"code":1,"msg":"ok","page":page,"pagecount":(count+PAGE-1)//PAGE,
                          "limit":PAGE,"total":count,"list":[vod(r,ids is not None) for r in rows],
                          "class":[{"type_id":k,"type_name":v} for k,v in CATEGORIES.items()]}
            else:
                return self.send_json({"error":"not found"},404)
            self.send_json(result)
        except ValueError:
            self.send_json({"error":"invalid parameters"},400)
        except sqlite3.Error:
            self.send_json({"error":"catalog unavailable"},503)

    def send_json(self, obj, status=200):
        body = json.dumps(obj,ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Cache-Control","no-store")
        self.send_header("Content-Type","application/json; charset=utf-8")
        self.send_header("Content-Length",str(len(body)))
        self.end_headers()
        self.wfile.write(body)

def main():
    import argparse
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="command",required=True)
    ingest = sub.add_parser("ingest")
    ingest.add_argument("source")
    ingest.add_argument("manifest")
    ingest.add_argument("--priority",type=int,default=100)
    serve = sub.add_parser("serve")
    serve.add_argument("--host",default="127.0.0.1")
    serve.add_argument("--port",type=int,default=8766)
    args = parser.parse_args()
    if args.command == "ingest":
        print("INGEST_OK",refresh(args.source,load_manifest(args.manifest),args.priority))
    else:
        os.environ["TVX_VERIFIED_ONLY"]="1"
        with closing(connect()):
            pass
        ThreadingHTTPServer((args.host,args.port),Handler).serve_forever()

if __name__ == "__main__":
    main()
