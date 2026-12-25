---
paths:
  - "branding/**"
  - "scripts/generate-launcher-icons.py"
  - "app/src/main/res/drawable/ic_*"
  - "app/src/main/res/mipmap-anydpi/**"
  - "app/src/*/res/values/app_icons.xml"
  - "app/src/*/AndroidManifest.xml"
  - "app/src/main/kotlin/org/iloni/fetch/appicon/**"
---

# Branding and icons

- `branding/` is the owner's brand source package. Never edit it by hand; `validation/validate.py` checks it.
- Launcher icons and Fetch's own drawings of them (`ic_brand`) are generated from it, all three channels' into `app/src/main/res` (`_preview` and `_dev`
  suffixes; stable's have none). After a change to the package, run `./scripts/dev.sh icons`.
- `check` refuses hand edits of generated icons, and copies in a channel's source set, which would override them.
- Never rename or remove the manifest's `*Icon` aliases: Android remembers which is enabled by name, so an installed app could
  lose its launcher entry.
- Never disable `MainActivity` itself: links, the browser role and `am start` must not depend on the icon.

How the app icon is switched: `docs/code/app.md`. Why: ADR 0002.
