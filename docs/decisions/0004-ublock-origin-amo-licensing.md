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
kept current with uBlock Origin's stable releases: `ublock-bump.yml` looks for a newer one every
week and opens a PR that moves the version, URL and hash together. It downloads the `.xpi` only to
a temporary folder, to check its hash and add-on ID and to compare its manifest with the pinned
release's, and never commits it or puts it in an artifact. An agent reviews that PR and merges it
if it is safe; new permissions go to the owner ([ADR 0005](0005-release-pipeline-and-self-updater.md)).

**How it is built (FET-15).** The pin is `UBlockOrigin.Pinned` in `:core:engine`. The
install starts with the engine's runtime (the first session), not at launch; an installed
copy at or above the pin is used as is, and a failed upgrade of an older one keeps the older
copy. An upgrade usually takes two starts: uBlock Origin listens to `runtime.onUpdateAvailable`,
so GeckoView keeps the new version ready (`ERROR_POSTPONED`) and applies it at its next start.
Until then the older copy blocks, its version is the one reported, and the same release is not
downloaded again (FET-138). GeckoView has no add-on updater of its own and Fetch never calls
`WebExtensionController.update`, so nothing replaces the pinned copy behind the review.
Once a day Fetch asks AMO's v5 API (`/api/v5/addons/addon/ublock-origin/`) for uBlock
Origin's current release and reports a newer one as `AdBlockerStatus.Installed.newerOnAmo`,
a prompt to move the pin; the installer can also follow AMO's release verified against
AMO's own hash (`UpdatePolicy.FollowAmo`), which is not used. uBlock Origin updates its
filter lists itself.

**Off for a site through its own popup (FET-250).** uBlock Origin keeps the sites it is off for to itself. Read in 1.78.2: it
listens to no messages from other extensions or the app, and the one list it takes from outside, managed storage, is read only as
it starts, and from a cached copy, so a change would take two restarts of it. GeckoView can only switch the whole add-on. A switch of Fetch's
own would need a changed copy or a way around the separation between extensions, so the menu opens uBlock Origin's popup instead,
through GeckoView's `ActionDelegate`. The title of its toolbar button says whether it is off for a page, which has the page reload
and marks the menu's button. Should that title change, only those two stop. **Revisit** if uBlock Origin or GeckoView offers a way to change the list.

## Consequences

- The repository and every APK remain MIT plus GeckoView's MPL-2.0; uBlock Origin reaches
  the device the same way it does in Firefox.
- A first launch without a network starts without uBlock Origin; the spec accepts this.
- **Revisit trigger:** if AMO changes its download URLs or signing, or uBlock Origin
  publishes a license exception for embedding, revisit how it is obtained.
