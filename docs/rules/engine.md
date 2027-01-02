---
paths:
  - "core/engine/**"
  - "app/src/main/kotlin/org/iloni/fetch/downloads/**"
---

# The engine adapter

- Only `:core:engine` imports `org.mozilla.geckoview`. Other modules use its interfaces.
- GeckoView allows one `GeckoRuntime` per process. Only `AppContainer` creates the engine, and the runtime starts lazily with the first
  session; never start it from a test.
- Leave no `GeckoResult` pending: what a page waits on goes through `EngineRequestQueue`, which ends with its session.
- A page's link goes through `EngineSession.loadLink`, never as the user's own, which only `loadUrl` is.
- Never listen to the insets of the window's root view (`setOnApplyWindowInsetsListener` on the decor), nor let GeckoView: it has room for one listener, so of several
  pages only the last one attached would hear of the keyboard. Tell each page its share through `EngineSurface`, and make the surface as much
  shorter unless the page fits the screen (`docs/code/pages.md`).

## Responses and downloads

- Whoever holds a `DownloadRequest` must save its `body` or `close()` it.
- Read a `WebResponse.body` in blocks: its single-byte `read()` does not return a byte.
- Neither closing it nor an interrupt ends a read already waiting (`READ_TIMEOUT_MS`, five minutes at most), so never wait for one
  to cancel (`FetchDownloadManager.copy`).

## Built-in extensions

- Raise an extension's manifest version with any change to it, or installed copies stay. That goes for all in
  `assets/extensions`: `favicons`, `darkpages`, `sitedata`, `linkpreviews`, `devconsole`, `pagefit` and `pagefoot`.
- What a page can keep a reference to, such as a wrapped `console.log`, must go on working once the extension is gone: a function
  exported from a content script throws then.
- Never log, store or act on what the dev console is told: it is the page's word, with cookies and sign-in headers in it. Only
  what the user typed goes to `DevConsoleBridge.evaluate`, and only what they confirmed to `changeStorage`, with the document they saw it in.
- Never use `cookies.remove`, which can take another cookie of the same name (`devconsole/storage.js`), nor list cookies without
  telling a private tab's store and other sites' partitions apart.
- Files in `assets/extensions/darkpages/darkreader` are Dark Reader's, unmodified and pinned by hash in `scripts/tests/test_dark_pages.py`. That engine replaces
  `runtime.sendMessage` for content scripts; use `bridge.js`'s copies beside it.
- Never commit or package uBlock Origin's code or lists, in tests either (ADR 0004).

## Site data

Clear a site with `clearDataFromBaseDomain`, never by host or with `SITE_DATA` or `AUTH_SESSIONS` (ADR 0001).

## Before handing over

Run the end-to-end tests for what changed (`docs/rules/e2e.md`): the unit tests have a fake engine. Moving GeckoView itself is in
`docs/rules/builds.md`.

Map of the code: `docs/code/engine.md`; for downloads, `docs/code/downloads.md`.
