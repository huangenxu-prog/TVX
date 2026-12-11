# TVX server prototype

Standard-library Python + SQLite. No media download, proxy, transcode or Android plugin execution. Default local bind: 127.0.0.1:8766 (not yet checked for collisions on the intended server). No changes to BusX are needed for local testing.

## Run
```sh
cd server
python3 -m unittest -v
TVX_DB=/tmp/tvx-test.sqlite3 python3 tvx.py serve
```
Health: /health. Native client: /v1/catalog?kind=movie&q=title&pg=1, /v1/play?id=ID&episode=NAME. TVBox experimental type-1 JSON endpoint: /vod; supports category, wd search, paging and ac=detail&ids=ID. Point an existing TVBox configuration's type-1 site API to this endpoint after network exposure has been configured and tested. Compatibility is not yet validated on the target TV.

## Authorized sources
A source manifest is a JSON object with an items array. Each item has id (stable within source), title, kind (movie/series/show/animation), year, optional season, optional identity (shared verified canonical ID), picture, description and episodes [{name,url}]. Only HTTP(S) direct media URLs compatible with TVBox serialization. Missing canonical IDs remain separate rather than risk merging unrelated films. Production adapters, automatic cross-source identity matching, episode normalization, live playlists, actual stream probes and on-demand signed URL resolution are not implemented yet.

Ingest a verified source snapshot:
```sh
TVX_DB=/tmp/tvx-test.sqlite3 python3 tvx.py ingest source_a /path/to/authorized-manifest.json --priority 10
```
For periodic synchronization, create a local (uncommitted) JSON file in the format {"sources":[{"id":"source_a","manifest":"/path/to/manifest.json","priority":10}]} and run `python3 sync.py /path/to/sources.json` with the same TVX_DB. HTTPS manifest URLs are also accepted. Failed or empty snapshots preserve existing data. No public sources have been enabled by default. Tests use synthetic fixtures only.

## Deployment plan
Aliyun BusX host: separate service, directory, database and port; initially bind loopback only, then validate before publishing. Proposed service budget: 300 MB steady-state, 500 MB peak; unmeasured. DediOne may fetch authorized source manifests that are not reliably reachable from Aliyun, not relay media by default. No existing Caddy, sing-box or BusX service modifications in this commit.
