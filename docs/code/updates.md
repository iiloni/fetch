# The self-updater: where the code is

In `updates/` and `ui/updates`. [The index](README.md) says how paths are shortened.

Decision and security rules: ADR 0005. The release assets it reads: [`docs/releases.md`](../releases.md).

## A release's way to the installer

`AppUpdater`, in `AppContainer`, reports each step as `UpdateState`.

1. **Check** the channel's GitHub Releases at launch, at most daily (`SharedPreferencesUpdateStore`), and from Settings. `GitHubReleases` and `ReleaseManifests` read
   `fetch-release.json`.
2. **Pick** the `arm64-v8a` or universal APK (`selectApk`).
3. **Download** it through `HttpUpdateClient`, only from `UpdateUrls`' release assets, with redirects only to GitHub's asset storage over HTTPS.
4. **Verify** it with `UpdateVerification`: size and SHA-256 against both the description and the `.sha256` file, then the package, version and signing
   certificates that `AndroidPackageInspector` reads, against the installed app.
5. **Hand it over** to Android's installer (`AndroidUpdateInstaller`): the `REQUEST_INSTALL_PACKAGES` permission, the "install unknown apps" screen when Fetch may not
   install yet, and a `FileProvider` scoped to the `updates` cache directory.

It deletes failed or cancelled downloads. On dev builds it stays `Unsupported` and never goes online.

## On screen

- `UpdatePromptHost`, mounted by `MainActivity`, announces each release the launch check finds once: a glass "Update available" dialog over the browser, held back
  while Settings is open, whose View update opens Settings on Updates.
- `UpdatesHost`, over the stateless `UpdatesPage`, fills Settings' Updates page: a status card with the next step as a full-width `UpdateButton`, the release's
  `ReleaseNotes` and the installed version.
