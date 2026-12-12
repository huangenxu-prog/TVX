"""Import an authorized extended M3U station list, never HLS segments."""

import json
import re
from contextlib import closing
from pathlib import Path
from urllib.parse import urljoin
from urllib.request import urlopen
import lines
import tvx


def ingest(source):
    if source.get("authorized") is not True or not re.fullmatch(
        r"[\w-]{1,64}", source["id"]
    ):
        raise ValueError("unapproved source")
    location = source["location"]
    base = location if location.startswith("https://") else ""
    with urlopen(base, timeout=12) if base else Path(location).open("rb") as f:
        data = f.read(tvx.LIMIT + 1)
    if len(data) > tvx.LIMIT:
        raise ValueError("playlist too large")
    text = data.decode("utf-8-sig").strip()
    if not text.startswith("#EXTM3U") or "#EXT-X-" in text:
        raise ValueError("expected a channel list")
    rows = []
    seen = {}
    pending = None
    for line in map(str.strip, text.splitlines()):
        if line.startswith("#EXTINF:"):
            if pending is not None:
                raise ValueError("missing address")
            info, _, name = line.rpartition(",")
            attrs = dict(re.findall(r'(tvg-id|tvg-logo)="([^"]*)"', info))
            pending = (attrs, name.strip())
        elif line and not line.startswith("#"):
            if not pending or not pending[1]:
                raise ValueError("missing station")
            attrs, name = pending
            pending = None
            channel = lines.digest(source["id"], attrs.get("tvg-id") or name)
            if channel in seen and (seen[channel] != name or not attrs.get("tvg-id")):
                raise ValueError("ambiguous channel")
            seen[channel] = name
            doc = lines.media(urljoin(base, line), source)
            if doc["format"] != "hls":
                raise ValueError("HLS required")
            rows.append(
                (
                    source["id"],
                    channel,
                    name,
                    attrs.get("tvg-logo", ""),
                    len(rows),
                    doc["url"],
                    int(source.get("priority", 100)),
                    json.dumps(lines.options(doc)),
                )
            )
    if pending or not rows or len(rows) > 500:
        raise ValueError("invalid station snapshot")
    with closing(tvx.connect()) as db, db:
        db.execute("DELETE FROM channels WHERE source=?", (source["id"],))
        db.executemany("INSERT INTO channels VALUES(?,?,?,?,?,?,?,?)", rows)
    return len(seen)
