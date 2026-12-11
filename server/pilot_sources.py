"""Opt-in network pilot with CC BY 3.0 Blender films, never downloads full media."""
import json
import tempfile
import time
from pathlib import Path
from urllib.request import Request, urlopen
import tvx

FILMS = [
    ("bbb","Big Buck Bunny","2008","BigBuckBunny","bf1f3fb5-b119-4f9f-9930-8e20e892b898"),
    ("sintel","Sintel","2010","Sintel","0eb052d0-fd51-43e6-aa33-ecdbf77a5d40"),
]
HOSTS = {
    "blender": ("https://video.blender.org/download/web-videos/{}-720.mp4",4,10),
    "google": ("https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/{}.mp4",3,20),
}

def rows_for(source):
    template, index, priority = HOSTS[source]
    return [dict(id=f[0],identity="blender:"+f[0],title=f[1],kind="movie",year=f[2],
                 description="© Blender Foundation | CC BY 3.0 | https://creativecommons.org/licenses/by/3.0/ | https://studio.blender.org/films/",
                 episodes=[dict(name="正片",url=template.format(f[index]))])
            for f in FILMS]

def probe(url):
    start = time.monotonic()
    req = Request(url,headers={"Range":"bytes=0-4095","User-Agent":"TVX-Pilot/1.0","Accept-Encoding":"identity"})
    try:
        with urlopen(req,timeout=8) as response:
            data = response.read(4096)
            status = response.status
            ok = status in (200,206) and len(data)>=12 and data[4:8]==b"ftyp"
            return {"reachable_mp4_header":ok,"http":status,"bytes":len(data),
                    "elapsed_ms":round((time.monotonic()-start)*1000)}
    except Exception as exc:
        return {"reachable_mp4_header":False,"error":type(exc).__name__,
                "elapsed_ms":round((time.monotonic()-start)*1000)}

def main():
    # A separate temporary DB means the production catalog remains untouched.
    previous = tvx.DB
    try:
        with tempfile.TemporaryDirectory(prefix="tvx-pilot-") as directory:
            tvx.DB = str(Path(directory)/"pilot.sqlite3")
            for source in HOSTS:
                rows = rows_for(source)
                tvx.refresh(source, rows, HOSTS[source][2])
                for row in rows:
                    result = probe(row["episodes"][0]["url"])
                    print("PROBE",source,row["id"],json.dumps(result),flush=True)
            total, items = tvx.catalog()
            counts = {item["title"]:len(tvx.offers_for(item["id"])) for item in items}
            print("CATALOG",json.dumps({"items":total,"offers":counts},ensure_ascii=False),flush=True)
            assert total == 2 and all(count==2 for count in counts.values())
            print("TVX_PILOT_MERGE_OK",flush=True)
    finally:
        tvx.DB = previous

if __name__=="__main__":
    main()
