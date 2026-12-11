# TVX server-first pilot

The TV client is a thin player and catalog UI. Keep the frozen four-by-two home grid, full-screen live entry and search layout. This document supersedes the earlier client-first sequence, not the UI requirements.

## Deployment boundaries
- Aliyun BusX host: TVX gets its own /opt/tvx checkout, /var/lib/tvx state, systemd unit and loopback port 8766. Verify the port before installation. No changes to BusX, existing Caddy or proxy configuration.
- DediOne: optional authorized metadata/config fetch or resolver worker; no media relay by default. A further VPS is conditional on measured need.
- Standard-library Python and SQLite are the initial implementation, avoiding extra framework dependencies. Existing search uses substring matching, not FTS5 yet.
- The initial systemd unit sets MemoryHigh=300M, MemoryMax=500M and lower CPU scheduling priority. These are limits, not measured memory usage. The sync job is not installed by this unit.

## CMS adapter
For an operator-approved HTTPS CMS JSON endpoint that returns complete paginated ac=detail results, create a private local config (not in Git):
```json
{
  "id": "provider_a",
  "authorized": true,
  "location": "https://example.org/api.php/provide/vod/",
  "priority": 10,
  "max_pages": 20,
  "kinds": {"1":"movie","2":"series"},
  "identities": {}
}
```
The example URL and type mapping are placeholders, not real sources. Confirm provider permissions and actual category IDs. Run `python3 cms_adapter.py /path/to/private-config.json` with TVX_DB set to the intended writable database. Only the first direct MP4/HLS group is imported. A complete valid snapshot is required; failures retain previous data. Canonical identity mapping is explicit; no unsafe title-only merge. Signed URLs, headers, episode normalization, live channel ingest, automatic health-based failover, T4/JAR and runtime resolution remain unimplemented.

## Local pilot
From a clean checkout at /opt/tvx, run `python3 -m unittest discover -s server -v` before installing the unit. If 8766 is occupied, stop and choose another unused port. Copy server/systemd/tvx.service to /etc/systemd/system/tvx.service, daemon-reload, start, and verify curl http://127.0.0.1:8766/health. The initial catalog may be empty; this is not a playback success. Do not expose the API publicly until actual sources and TVBox compatibility are tested. No production provider or video relay is enabled by default.
