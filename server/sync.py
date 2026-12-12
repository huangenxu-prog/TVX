"""Unified sequential refresh, keeping each source snapshot independent."""
import argparse
import json
import sys
from pathlib import Path
import archive_adapter
import cms_adapter
import github_config
import openfilm_sync
import tvx
import t4_catalog

def refresh_one(s,cache_dir):
    kind=s.get("format","manifest")
    source=s["id"]
    if s.get("authorized") is not True:
        raise ValueError("operator must confirm authorization")
    if kind=="m3u":
        import live
        return live.ingest(s)
    if kind=="blender":
        if source!="blender_official":
            raise ValueError("unexpected Blender source ID")
        if s.get("registry","bundled")=="bundled":
            config=json.loads((Path(__file__).resolve().parents[1]/openfilm_sync.PATH).read_text())
            openfilm_sync.validate(config)
            mode="bundled"
        else:
            config,mode=github_config.cached(openfilm_sync.REPO,openfilm_sync.PATH,"main",
                                             cache_dir/"blender-config.json",openfilm_sync.validate)
        print("CONFIG",source,mode,flush=True)
        rows=[openfilm_sync.resolve(f) for f in config["films"]]
    elif kind in ("t4","spider"):
        return t4_catalog.ingest(s)
    elif kind=="cms":
        rows=cms_adapter.snapshot(s)
    elif kind=="archive":
        if source!="archive_prelinger_pilot":
            raise ValueError("unexpected Archive pilot ID")
        rows=archive_adapter.snapshot(int(s.get("limit",12)))
    elif kind=="manifest":
        rows=tvx.load_manifest(s["manifest"])
    else:
        raise ValueError("unsupported source format")
    return tvx.refresh(source,rows,int(s.get("priority",100)))

def run(sources,cache_dir,runner=refresh_one):
    ids=[s["id"] for s in sources]
    if len(set(ids))!=len(ids):
        raise ValueError("duplicate source IDs")
    failed=0
    for s in sources:
        try:
            count=runner(s,cache_dir)
            print("SYNC_OK",s["id"],count,flush=True)
        except Exception as e:
            failed+=1
            print("SYNC_FAILED",s["id"],type(e).__name__,file=sys.stderr,flush=True)
    return int(failed>0)

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--verify",action="store_true")
    p.add_argument("config",nargs="?",type=Path)
    p.add_argument("--cache-dir",type=Path,default=Path("/var/lib/tvx"))
    args=p.parse_args()
    config=args.config or args.cache_dir/"sources.local.json"
    if args.config or config.exists():
        sources=json.loads(config.read_text(encoding="utf-8"))["sources"]
    else:
        sources=[{"id":"blender_official","format":"blender","authorized":True,"priority":10}]
    if config.exists():
        import os
        os.environ["TVX_SOURCES"]=str(config.resolve())
    result=run(sources,args.cache_dir)
    if args.verify:
        import verify
        approved={s["id"] for s in sources if s.get("authorized") is True}
        result |= verify.run(approved)
    return result

if __name__=="__main__":
    sys.exit(main())
