# The design system: where the code is

`:core:design`, all provided by `FetchTheme`. It has no engine or data dependencies.

Decision: ADR 0002, which has the reasons, the measures and what was tried and dropped.

| What | Where |
| --- | --- |
| Colors | `FetchPalette` holds raw colors. `FetchColors` holds the roles, including glass, destructive, private-mode and tab group colors, in light, dark and pure black schemes picked by `fetchColors`. `contrastRatio` is for their tests |
| Type | `FetchFonts` (Figtree and Bricolage Grotesque, bundled in `res/font`) and `FetchTypography`, whose `code` is the device's own monospace |
| Shape and space | `FetchRadii`, `FetchShapes`, `FetchSpacing` |
| Haptics | `FetchHaptics` |

## Glass

- `fetchGlass`, `fetchGlassThick` and `fetchGlassSource` are Haze glass, with tint and solid fallbacks. The glass casts `softShadow`, blurred onto the canvas so that it fades out
  rather than stopping in a line. Each ends in a layout step of its own, so a container's changing layers never strand its
  drawing.
- `FetchShade` has what is in it on dark or light glass whatever the theme, for what lies under something with a shade of its own.
- `fetchSiteWash` is the open site's wash over the glass, through `LocalFetchGlassWash`. It is read only while drawing, so no Haze style is rebuilt.
- `fetchGlassEdge` is the feathered glass that Fetch's own screens scroll under.
- `fetchPageBottomEdge` is the bottom of a web page blurred in its own colors.

## The top of the page

- `FetchTopSafeArea` puts the page below the status bar and clear of side bars and cutouts, and records it into a `FetchPageEdge`.
- `FetchStatusBarEdge` is the status bar's fill: the page's color, with glass fading in as the page's content covers it. That glass is the recording
  mirrored up from the page's top edge, blurred under a veil of the page's background and feathered into the page, or that
  background alone without a live blur. It is never the theme's tint.

## Motion

- `FetchMotion` has the springs and eased curves. `FRACTION_THRESHOLD` and `animateFractionAsState` are for springs on a fraction that crosses the screen.
- `rememberFetchPopover` and `fetchPopover` are the motion menus and popovers share: out of the control that opened them on `FetchMotion.menu`, and back toward it with
  a Back gesture. With reduced motion it is a fade alone.
- `fetchGlassFade` fades other glass without cutting its shadow off.
