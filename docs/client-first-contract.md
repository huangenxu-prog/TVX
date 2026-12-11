# TVX client-first integration contract

Approved development order: client -> server -> integration. No additional
unmodified upstream APK is a delivery milestone.

## Phase 1: client

Target: MiTV4-ANSM0, Android 6.0.1/API 23, armeabi-v7a only.
Reuse TVBoxOS playback components, not its source-centric navigation.
Keep the previously approved TVX visual design and remote interaction.
The client talks to one TVX gateway; no third-party Spider execution,
source picker, provider account, cookie or parsing configuration in the
normal client workflow.

Build the UI and playback against a deterministic mock gateway first.
Use a local/authorized H.264/AAC MP4 and HLS fixture for player tests.
Use real playback events, not simulated playback success.
The base URL is configurable independently of source configuration.

## Versioned client API

All responses JSON except the actual media URL. IDs are opaque strings.
UTF-8; HTTP 200 on success. Unknown fields ignored by clients.
The following is the v1 integration target; entries marked new/extended
are not implemented by this document.

| Method | Route | Response | Current server status |
| --- | --- | --- | --- |
| GET | /health | status, items | existing |
| GET | /v1/catalog?kind=&q=&pg=1 | total, page, items[] | existing |
| GET | /v1/detail?id=... | item | new |
| GET | /v1/episodes?id=... | episodes[] (strings) | existing |
| GET | /v1/play?id=...&episode=... | offers[] | existing; extend as below |
| GET | /v1/live | channels[] | new |
| GET | /v1/live/play?id=... | offers[] | new |

Catalog item: id, title, kind, year, season, picture, description.
Kinds: movie, series, show, animation; empty kind means home/all.
Page size: 24; render eight cards per visible screen, not per HTTP page.
Detail returns the same item fields.
Episodes: ordered labels (server must provide natural episode order).
Live channel: id, name, logo; empty list is valid.

Playback offer: opaque offer_id, url, format (mp4/hls), headers (optional
object), priority (ascending); optional expires_at. Existing direct offers
lack format/headers/offer_id: normalize at the gateway before final
integration. Never expose provider credentials. HTTP 404 means no
available offer; 503 means temporarily unavailable. Other HTTP failures
are shown as retryable or terminal as appropriate, never fake playback.

The client attempts returned compatible offers in order, once per offer.
If all fail, a subsequent /v1/play or /v1/live/play request may provide
failed_offer_ids (comma-separated opaque IDs); gateway excludes them and
resolves the next authorized candidate. Bounded attempts; retain position
when changing a VOD stream; no automatic retry loop. No source names in
normal UI. Live returns to last available channel.

## Phase 2: server

Retain existing deployment and SQLite catalog. Implement missing/extended
routes, authorized direct playback resolution, conservative identity
matching, availability filtering, stable offer IDs and bounded fallback.
Provider-specific metadata stays server-side. No login-required cloud-drive
results, no media relaying or bypass of third-party access controls.
Android-only guarded JARs were registered but failed JVM initialization;
they are not viable server sources without a supported authorized runtime.
Do not modify unrelated services.

## Phase 3: integration

Contract fixtures -> client tests -> gateway tests -> end-to-end tests ->
one ARM32 acceptance APK, isolated from original TVBox.
No claims of on-device playback or stability before actual verification.
No UI redesign without approval. No further upstream-only test packages.
