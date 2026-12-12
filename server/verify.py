"""Offline admission worker. Never run FFmpeg in a TV request thread."""

import hashlib
import json
import re
import subprocess
import time
from contextlib import closing
from fractions import Fraction
from urllib.request import Request, urlopen
import lines
import t4_catalog
import tvx


def accessible(doc, live):
    headers = doc["headers"].copy()
    if doc["format"] == "mp4":
        headers["Range"] = "bytes=0-1"
    with urlopen(Request(doc["url"], headers=headers), timeout=10) as res:
        if doc["format"] == "mp4":
            if (
                res.status != 206
                or not res.headers.get("Content-Range", "").startswith("bytes 0-1/")
                or len(res.read(2)) != 2
            ):
                raise ValueError("range")
        else:
            data = res.read(tvx.LIMIT + 1)
            if len(data) > tvx.LIMIT or not data.lstrip().startswith(b"#EXTM3U"):
                raise ValueError("playlist")
            if live and (
                b"#EXT-X-ENDLIST" in data or b"#EXT-X-MEDIA-SEQUENCE" not in data
            ):
                raise ValueError("live media playlist required")


def decode(doc, seconds=10, seek=0, realtime=False):
    args = [
        "ffmpeg",
        "-hide_banner",
        "-nostdin",
        "-nostats",
        "-xerror",
        "-threads",
        "2",
        "-protocol_whitelist",
        "http,https,tcp,tls,httpproxy",
    ]
    if doc["headers"]:
        args.extend(
            ["-headers", "".join(f"{k}: {v}\r\n" for k, v in doc["headers"].items())]
        )
    if seek:
        args.extend(["-ss", str(seek)])
    if realtime:
        args.append("-re")
    args.extend(
        [
            "-i",
            doc["url"],
            "-t",
            str(seconds),
            "-map",
            "0:v:0",
            "-map",
            "0:a:0",
            "-threads",
            "1",
            "-f",
            "framecrc",
            "-",
        ]
    )
    p = subprocess.run(args, capture_output=True, timeout=seconds * 2 + 35)
    if p.returncode:
        raise ValueError("decode")
    if b"(h264 " not in p.stderr or b"(aac " not in p.stderr:
        raise ValueError("codec")
    dims = re.search(rb"#dimensions 0: (\d+)x(\d+)", p.stdout)
    if not dims or int(dims[1]) > 1280 or int(dims[2]) > 720:
        raise ValueError("resolution")
    bases = {}
    ticks = [0, 0]
    frames = [0, 0]
    for line in p.stdout.decode().splitlines():
        if line.startswith("#tb "):
            stream, base = line[4:].split(": ")
            bases[int(stream)] = Fraction(base)
        elif line.startswith(("0,", "1,")):
            index = int(line[0])
            ticks[index] += int(line.split(",")[3])
            frames[index] += 1
    if any(frames[i] < 2 or ticks[i] * bases[i] < seconds - 0.5 for i in range(2)):
        raise ValueError("short stream")
    if frames[0] > seconds * 30 + 1:
        raise ValueError("frame rate")
    return frames


def record(key, stage, reason):
    with closing(tvx.connect()) as db, db:
        db.execute(
            """INSERT INTO checks VALUES(?,?,?,?,?)
            ON CONFLICT(key) DO UPDATE SET checked=excluded.checked,
            failures=CASE WHEN excluded.failures=0 THEN 0 ELSE failures+1 END,
            stage=excluded.stage,reason=excluded.reason""",
            (key, int(time.time()), int(bool(reason)), stage, reason),
        )
        n = db.execute("SELECT failures FROM checks WHERE key=?", (key,)).fetchone()[0]
    return "persistent" if n >= 3 else "temporary" if n else "decoded"


def sample(doc, offset=120):
    """Compare equal-position PCM. Conservative: different audio encodes may be rejected."""
    args = [
        "ffmpeg",
        "-v",
        "error",
        "-nostdin",
        "-xerror",
        "-protocol_whitelist",
        "http,https,tcp,tls,httpproxy",
    ]
    if doc["headers"]:
        args.extend(
            ["-headers", "".join(f"{k}: {v}\r\n" for k, v in doc["headers"].items())]
        )
    args.extend(
        [
            "-ss",
            str(offset),
            "-i",
            doc["url"],
            "-t",
            "5",
            "-vn",
            "-ac",
            "1",
            "-ar",
            "8000",
            "-f",
            "s16le",
            "-",
        ]
    )
    pcm = subprocess.run(args, capture_output=True, timeout=45, check=True).stdout
    if len(pcm) != 80000 or len(set(pcm)) < 16:
        raise ValueError("insufficient audio")
    return hashlib.sha256(pcm).hexdigest()


def run(approved=None):
    with closing(tvx.connect()) as db, db:
        db.execute("DELETE FROM checks WHERE key NOT IN (SELECT key FROM routes)")
        rows = db.execute("""SELECT *,count(*) OVER (PARTITION BY item,episode) copies,
          row_number() OVER(PARTITION BY item,episode ORDER BY priority,source,key) position
          FROM routes ORDER BY priority,source,key""").fetchall()
    failed = 0
    for row in rows:
        if approved is not None and row["source"] not in approved:
            record(row["key"], "disabled", "not approved")
            continue
        stage = "catalog"
        reason = ""
        frames = []
        try:
            sources = t4_catalog.source_config() if row["mode"] == "dynamic" else {}
            doc = lines.resolve(row, sources)
            stage = "resolved"
            accessible(doc, row["mode"] == "live")
            stage = "accessible"
            frames = decode(doc)
            if row["copies"] > 1 and row["mode"] != "live":
                pair = (row["item"], row["episode"])
                with closing(tvx.connect()) as db:
                    saved = db.execute(
                        "SELECT signature FROM timelines WHERE item=? AND episode=?",
                        pair,
                    ).fetchone()
                # Only the preferred line may establish a new reference.
                if not saved and row["position"] != 1:
                    raise ValueError("missing reference")
                try:
                    signature = "120:" + sample(doc)
                except ValueError:
                    signature = "12:" + sample(doc, 12)
                if saved and signature != saved[0]:
                    raise ValueError("timeline mismatch")
                if not saved:
                    with closing(tvx.connect()) as db, db:
                        db.execute(
                            "INSERT INTO timelines VALUES(?,?,?)", (*pair, signature)
                        )
            stage = "decoded"
        except Exception as exc:
            reason = (
                str(exc)
                if type(exc) is ValueError
                and str(exc)
                in (
                    "range",
                    "codec",
                    "resolution",
                    "frame rate",
                    "short stream",
                    "timeline mismatch",
                    "decode",
                    "expired",
                )
                else type(exc).__name__
            )
            failed += 1
        status = record(row["key"], stage, reason)
        print(
            json.dumps(
                dict(
                    route=row["key"],
                    source=row["source"],
                    stage=stage,
                    status=status,
                    frames=frames,
                    error=reason,
                )
            ),
            flush=True,
        )
    return int(bool(failed) or not rows)


if __name__ == "__main__":
    raise SystemExit(run())
