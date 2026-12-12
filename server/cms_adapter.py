"""Adapter for operator-authorized CMS JSON APIs with direct MP4/HLS media."""
import argparse
import json
from pathlib import Path
from urllib.parse import parse_qsl, urlencode, urlsplit, urlunsplit
from urllib.request import urlopen

import tvx

def fetch_json(url):
    if urlsplit(url).scheme != "https":
        raise ValueError("CMS API must use HTTPS")
    with urlopen(url, timeout=15) as response:
        raw = response.read(tvx.LIMIT + 1)
    if len(raw) > tvx.LIMIT:
        raise ValueError("CMS response exceeds limit")
    return json.loads(raw)

def page_url(base, page):
    p = urlsplit(base)
    query = dict(parse_qsl(p.query))
    query.update(ac="detail", pg=str(page))
    return urlunsplit((p.scheme, p.netloc, p.path, urlencode(query), ""))

def convert(row, kinds, identities):
    local_id = str(row["vod_id"])
    kind = kinds.get(str(row.get("type_id", "")))
    if kind not in tvx.CATEGORIES:
        return None
    # First direct-play group only. Other providers remain independent offers.
    episodes = []
    for group in str(row.get("vod_play_url") or "").split("$$$"):
        candidate = []
        for entry in group.split("#"):
            name, sep, url = entry.partition("$")
            if not sep:
                name, url = "正片", name
            try:
                url = tvx.media_url(url.strip())
            except ValueError:
                continue
            if not urlsplit(url).path.lower().endswith((".mp4", ".m3u8")):
                continue
            if name.strip() and not any(c in name for c in "$#\r\n"):
                candidate.append({"name":name.strip(), "url":url})
        if candidate:
            episodes = candidate
            break
    if not episodes:
        return None
    identity = identities.get(local_id, {})
    return {"id":local_id, "title":row["vod_name"], "kind":kind,
            "year":str(row.get("vod_year") or ""), "season":str(identity.get("season","")),
            "aliases":identity.get("aliases",[]), "edition":identity.get("edition",""), "identity":str(identity.get("id","")), "picture":row.get("vod_pic") or "",
            "description":row.get("vod_content") or "", "episodes":episodes}

def snapshot(source, fetch=fetch_json):
    if source.get("authorized") is not True:
        raise ValueError("operator must confirm authorization")
    max_pages = int(source.get("max_pages", 20))
    if not 1 <= max_pages <= 100:
        raise ValueError("max_pages must be between 1 and 100")
    rows, seen = [], set()
    expected = None
    for page in range(1, max_pages + 1):
        data = fetch(page_url(source["location"], page))
        if str(data.get("code")) != "1" or int(data["page"]) != page:
            raise ValueError("invalid CMS page")
        pages = int(data["pagecount"])
        if expected is None:
            expected = pages
        if pages != expected or pages < 1 or pages > max_pages:
            raise ValueError("incomplete or changing CMS snapshot")
        entries = data["list"]
        if not isinstance(entries,list) or not entries:
            raise ValueError("empty CMS page")
        for row in entries:
            local_id = str(row["vod_id"])
            if local_id in seen:
                raise ValueError("duplicate CMS item across pages")
            seen.add(local_id)
            item = convert(row, source["kinds"], source.get("identities", {}))
            if item:
                rows.append(item)
        if page == pages:
            if "total" in data and int(data["total"]) != len(seen):
                raise ValueError("CMS total does not match collected snapshot")
            return rows
    raise ValueError("incomplete CMS snapshot")

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("config", type=Path)
    args = parser.parse_args()
    source = json.loads(args.config.read_text(encoding="utf-8"))
    count = tvx.refresh(source["id"], snapshot(source), source.get("priority",100))
    print("CMS_SYNC_OK", source["id"], count)

if __name__ == "__main__":
    main()
