# 0002: Design system and glass

Status: accepted (2026-12-20)

## Context

Fetch should feel like a sibling of Catch, Throw and Bounce (warm neutrals, calm glass,
springy motion) while standing alone as a native Compose app with its own identity. A
browser's chrome sits over arbitrary page content, so its glass must stay legible over
anything, and the engine's rendering surface limits what can be blurred.

## Decisions

**Tokens live in `:core:design`.** `FetchPalette` holds raw colors; `FetchColors` holds the
semantic roles UI reads (`background`, `surface`, `content`, `contentMuted`, `accent`,
`onAccent`, `glassTint`, ...), with a light and a dark set. `FetchTheme` provides them and
maps them onto Material 3's color scheme, so Material components can be used where they fit
without bringing Material's look.

**Warm graphite neutrals, Royal Iris accent.** The neutrals are the companion apps' OKLCH
tokens converted to sRGB. The accent is the stable channel's Royal Iris: its mid stop
`#3E37BD` on light, with cream lettering, and `#9EA4FF` (OKLCH 0.75 0.13 280, the same hue
lifted) on dark, with graphite lettering. Every text pair clears 4.5:1 and primary text 7:1,
on every surface and on glass; `FetchColorsTest` enforces it and checks the Royal Iris stops
against `branding/`. Channel colors (preview, dev) identify builds in their icons only; the
interface accent is the same on every channel.

**Glass is Haze over a `TextureView`, tint over a `SurfaceView`.** The bar, sheets and tab
switcher blur the page behind them with Haze when GeckoView renders through
`BACKEND_TEXTURE_VIEW`, whose frames are part of the view hierarchy. With
`BACKEND_SURFACE_VIEW`, whose frames Compose cannot sample, the same surfaces fall back to
`glassTint`, an opaque-enough translucent fill. The engine adapter reports which backend is
in use; the glass modifier picks the treatment. Legibility never depends on the blur.

**Type: Figtree and Bricolage Grotesque.** Figtree for interface text, Bricolage Grotesque
for display text (the new tab page, empty states). Both are OFL-licensed and will be bundled
as font resources with their licenses, never fetched from Google Fonts at runtime. Until
they are added the theme uses the platform font.

**Motion is springs from one place.** `FetchMotion` defines the springs for bar morphs,
sheets and quick state changes. Components take them from `FetchTheme.motion`, never their
own `tween`s, so interruptions retarget smoothly and the app moves as one system. Haptics
follow the same rule: a small central set of patterns (gesture threshold crossed,
confirmation, rejection) used by name.

## Consequences

- A new color must be added as a semantic role with contrast coverage in the test, not used
  raw in a screen.
- The `SurfaceView` fallback must be designed as a first-class look, not a degraded one.
- **Revisit trigger:** if GeckoView's `TextureView` backend costs measurable battery or
  frame time on the target devices, default to `SurfaceView` and keep blur for sheets only.
