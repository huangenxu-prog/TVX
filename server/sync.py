"""Refresh operator-configured, authorized catalogs sequentially."""
import argparse
import json
import sys
import tvx

def main():
    p=argparse.ArgumentParser()
    p.add_argument("config")
    args=p.parse_args()
    with open(args.config,encoding="utf-8") as f:
        sources=json.load(f)["sources"]
    failed=0
    for s in sources:
        try:
            count=tvx.refresh(s["id"],tvx.load_manifest(s["manifest"]),s.get("priority",100))
            print(s["id"],"OK",count,flush=True)
        except Exception as e:
            failed+=1
            print(s.get("id","unknown"),"FAILED",type(e).__name__,file=sys.stderr,flush=True)
    return int(failed>0)

if __name__=="__main__":
    sys.exit(main())
