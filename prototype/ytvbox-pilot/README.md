# Y-TVBOX Preview 1 — fallback pilot

Upstream target: lunatickochiya/Y-TVBOX@6863564c47aff638949363fbac37c61bcfbf4e54 (AGPL-3.0). This directory is an independent prototype, not the upstream Android application.

Local test (JDK with Java 8 target support):

```sh
cd prototype/ytvbox-pilot
javac --release 8 FallbackPilot.java
java FallbackPilot
```

Expected: FALLBACK_PILOT_OK. Tested with synthetic fixtures only.

Implemented: strict episode label normalization, composite resource identity, same-VOD alternate lines before other sites, same-warehouse restriction, candidate deduplication, bounded attempts, stale callback rejection, cancellation and playback-progress confirmation.

Limitations: cross-site eligibility requires reliable title, year, type and edition metadata; unknown edition is intentionally excluded. Matching numbers alone cannot establish actual video identity. No actual player callback, search UI, persistent memory, provider network access or subscription integration is implemented. No third-party code or source configuration is embedded. Cross-warehouse switching is disabled. No APK has been produced.

Integration plan: import the pinned upstream tree separately; retain its licensing and native dependencies; connect SearchActivity / DetailActivity to grouped candidates, SourceViewModel to request identity, and PlayActivity / PlayFragment / VodController to the original retry exhaustion and actual playback events. Validate both player paths with controlled authorized media fixtures before testing authorized providers and Android 6.0 ARM32 hardware. Keep existing TVX main and upstream untouched. Do not bypass provider authorization.

The existing TVX repository did not contain the pinned upstream commit at the time of this pilot; direct git fetch was unavailable in the execution environment. This branch therefore starts from TVX main, not the Y-TVBOX tree.
