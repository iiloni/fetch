---
paths:
  - "core/design/**"
---

# The design system

- `:core:design` has no engine or data dependencies.
- Colors, motion and haptics come from its tokens (`FetchTheme.colors`, `FetchTheme.motion`). A new color is a semantic role in `FetchColors` with contrast coverage in
  `FetchColorsTest`; never use a raw color in a screen.
- Glass must stay legible without the blur: over any page, in every scheme, and with the `SurfaceView` fallback (ADR 0002).
- Reduced motion is part of every transition.

Map of the code: `docs/code/design.md`.
