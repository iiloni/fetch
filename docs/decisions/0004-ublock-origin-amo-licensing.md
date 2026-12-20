# 0004: uBlock Origin from addons.mozilla.org

Status: accepted (2026-12-20)

## Context

uBlock Origin is a core part of Fetch's privacy story ([spec](../spec.md)), and GeckoView
runs it with its full filtering API. uBlock Origin is licensed GPL-3.0; Fetch is MIT.
Committing its source or bundling its `.xpi` in the APK would make Fetch's repository and
APKs distribute GPL code, which the project wants to avoid entirely.

## Decisions

**Never in the repository or an APK.** No uBlock Origin source, `.xpi` or filter list is
committed, vendored or packaged as an asset, including in tests.

**Fetched on first launch from addons.mozilla.org.** The app downloads the AMO-signed `.xpi`
of a pinned version over HTTPS from addons.mozilla.org and installs it through GeckoView's
`WebExtensionController`, which also verifies Mozilla's signature. Until it is installed
(offline first launch, failed download), Tracking Protection still protects every page and
the app retries quietly on the next launch with a network.

**The download is verified against a pinned SHA-256.** The pinned version's AMO file URL and
SHA-256 hash are constants in `:core:engine`. A download whose hash differs is discarded and
reported, never installed. Moving to a new uBlock Origin version is a reviewed PR that
updates the URL and the hash together **(default)**.

**Updates follow the pin, not AMO.** GeckoView's automatic add-on updates are off for it
**(default)**, so the installed version is always the reviewed one. The pinned version is
kept current with uBlock Origin's stable releases.

## Consequences

- The repository and every APK remain MIT plus GeckoView's MPL-2.0; uBlock Origin reaches
  the device the same way it does in Firefox.
- A first launch without a network starts without uBlock Origin; the spec accepts this.
- **Revisit trigger:** if AMO changes its download URLs or signing, or uBlock Origin
  publishes a license exception for embedding, revisit how it is obtained.
