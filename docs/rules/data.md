---
paths:
  - "core/data/**"
---

# Stored data

- Only one agent should change the Room schema at a time: versions are sequential and each needs a migration (see
  `WORKTREES.md`, "Parallel schema changes").
- A schema change needs a version bump, a migration and the regenerated JSON in `core/data/schemas`, which is committed.
- Repositories are interfaces in `:core:data`; their Room or DataStore implementations stay `internal`. Callers never see entities or
  DAOs.
- Nothing of a private tab is stored.
- Treat an imported bookmark file as untrusted (`docs/bookmark-files.md`).

Map of the code: `docs/code/data.md`.
