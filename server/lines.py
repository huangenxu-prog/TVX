"""Shared route identities, admission and client offer selection."""

import hashlib
import json
import os
import re
import time
from contextlib import closing
from urllib.parse import urlsplit
import tvx


def digest(*values):
    return hashlib.sha256(json.dumps(values, sort_keys=True).encode()).hexdigest()[:32]


def schema(db):
    db.create_function("route", -1, digest, deterministic=True)
    db.executescript("""
    CREATE TABLE IF NOT EXISTS aliases(
      item TEXT REFERENCES items(id) ON DELETE CASCADE, source TEXT, alias TEXT,
      PRIMARY KEY(item,source,alias));
    CREATE TABLE IF NOT EXISTS media_options(
      item TEXT, source TEXT, episode TEXT, url TEXT, options TEXT,
      PRIMARY KEY(item,source,episode,url),
      FOREIGN KEY(item,source,episode,url) REFERENCES offers ON DELETE CASCADE);
    CREATE TABLE IF NOT EXISTS channels(
      source TEXT, channel TEXT, name TEXT, logo TEXT, ordinal INTEGER,
      url TEXT, priority INTEGER, options TEXT, PRIMARY KEY(source,channel,url));
    CREATE TABLE IF NOT EXISTS timelines(
      item TEXT, episode TEXT, signature TEXT, PRIMARY KEY(item,episode));
    CREATE TABLE IF NOT EXISTS checks(
      key TEXT PRIMARY KEY, checked INTEGER, failures INTEGER, stage TEXT, reason TEXT);
    CREATE TEMP VIEW routes AS
      SELECT o.*, m.options, '' flag, '' token, 'direct' mode,
        route('direct',item,source,episode,url,m.options) key
        FROM offers o LEFT JOIN media_options m USING(item,source,episode,url)
      UNION ALL SELECT item,source,episode,'',priority,NULL,flag,token,'dynamic',
        route('dynamic',item,source,episode,flag,token) FROM t4_offers
      UNION ALL SELECT channel,source,'',url,priority,options,'','','live',
        route('live',source,channel,url,options) FROM channels;
    """)
    # Raw catalog access remains available to importers and offline unit tests.
    condition = "1"
    if os.getenv("TVX_VERIFIED_ONLY") == "1":
        condition = """c.failures=0 AND c.stage='decoded'
            AND c.checked>strftime('%s','now')-28800"""
    db.execute(
        """CREATE TEMP VIEW admitted AS SELECT r.* FROM routes r
        LEFT JOIN checks c USING(key) WHERE ("""
        + condition
        + """)
        AND COALESCE(json_extract(options,'$.expires_at'),0) NOT BETWEEN 1 AND
        CAST(strftime('%s','now') AS INTEGER)+15"""
    )


def options(raw):
    headers = raw.get("headers") or {}
    if not isinstance(headers, dict):
        raise ValueError("invalid headers")
    out = {}
    for k, v in headers.items():
        if (
            k.lower() not in ("user-agent", "referer", "origin", "accept")
            or not isinstance(v, str)
            or re.search(r"[\x00-\x1f\x7f]", v)
        ):
            raise ValueError("unsupported header")
        out[k.title()] = v
    expiry = int(raw.get("expires_at") or 0)
    if expiry < 0:
        raise ValueError("invalid expiry")
    return {"headers": out, "expires_at": expiry}


def media(url, raw):
    path = urlsplit(tvx.media_url(url)).path.lower()
    fmt = (
        "mp4"
        if path.endswith(".mp4")
        else "hls" if path.endswith(".m3u8") else raw.get("format")
    )
    if fmt not in ("mp4", "hls"):
        raise ValueError("unsupported format")
    return dict(options(raw), url=url, format=fmt)


def playable(doc):
    return not doc["expires_at"] or doc["expires_at"] > time.time() + 15


def resolve(row, sources):
    if row["mode"] != "dynamic":
        doc = media(row["url"], json.loads(row["options"] or "{}"))
    else:
        from t4_catalog import provider_client

        client = provider_client(sources[row["source"]])
        client.timeout = 2
        doc = client.play(row["flag"], row["token"])
        doc = media(doc["url"], doc)
    if not playable(doc):
        raise ValueError("expired")
    # One id per concrete address, also across providers returning the same URL.
    return dict(
        doc,
        offer_id=digest(row["item"], row["episode"], doc["url"]),
        priority=row["priority"],
        source=row["source"],
    )


def channels():
    with closing(tvx.connect()) as db:
        return [dict(r) for r in db.execute("""SELECT DISTINCT channel id,name,logo
            FROM channels c WHERE EXISTS (SELECT 1 FROM admitted a
            WHERE mode='live' AND a.item=c.channel AND a.source=c.source)
            ORDER BY priority,source,ordinal""")]


def play(item, episode, live, exclusions, dynamic_only=False):
    from t4_catalog import episodes, source_config

    if not live and not episode:
        names = episodes(item)
        if len(names) > 1:
            raise ValueError("episode required")
        episode = names[0] if names else ""
    modes = (
        "mode='live'" if live else "mode='dynamic'" if dynamic_only else "mode!='live'"
    )
    where = " WHERE item=? AND episode=? AND " + modes
    with closing(tvx.connect()) as db:
        args = (item, episode)
        rows = db.execute(
            "SELECT * FROM admitted" + where + " ORDER BY priority,source,key", args
        ).fetchall()
        known = db.execute("SELECT 1 FROM routes" + where + " LIMIT 1", args).fetchone()
    seen = set(filter(None, exclusions.split(",")))
    out = []
    sources = None
    attempts = 0
    deadline = time.monotonic() + 9
    unavailable = bool(known and not rows)
    for row in rows:
        try:
            if row["mode"] == "dynamic":
                if attempts >= 4 or time.monotonic() >= deadline:
                    continue
                attempts += 1
                if sources is None:
                    sources = source_config()
            try:
                offer = resolve(row, sources)
            except ValueError as exc:
                if (
                    str(exc) != "expired"
                    or row["mode"] != "dynamic"
                    or attempts >= 4
                    or time.monotonic() >= deadline
                ):
                    raise
                attempts += 1
                offer = resolve(row, sources)
        except (OSError, ValueError, KeyError, TypeError, AttributeError):
            unavailable = True
            continue
        if offer["offer_id"] not in seen:
            seen.add(offer["offer_id"])
            out.append(offer)
            if len(out) == 4:
                break
    return out, 200 if out else 503 if unavailable else 404
