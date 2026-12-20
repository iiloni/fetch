# Fetch · Brand Source Specification

**Version:** 1.0  
**Wordmark:** `Fetch` (titlecase, Manrope ExtraBold 800, no tagline — see note below)  
**Concept:** Folded Pane + Pill (Concept 2, refined without inner dot)  
**Reference Parity:** Mirrors the 21-file channel layout (`stable/`, `preview/`, `dev/`) of `dial-brand-source.zip` and copies shared Preview (`#8C68FF → #6044CF → #3B2AA6`, horizontal vector) and Dev (`#9AD6FA → #69B3F4 → #3C86EC`, diagonal vector) channel tokens verbatim.

---

## 1. Canvas & Geometry

| Property | Value |
| :--- | :--- |
| Canvas | `1024 × 1024 px` |
| Tile corner radius | `228 px` (`0 px` for adaptive background & PWA maskable) |
| Optical center offset | `translate(514.6, 528.4)` (corrects the `-2.6, -16.4` union midpoint of the rotated panes) |
| Back pane | `446 × 446 px`, `rx = 116`, rotated `-11°`, frosted translucent fill |
| Front pane | `470 × 470 px`, `rx = 118`, rotated `+6°`, warm cream / channel-tinted highlight |
| Floating pill | `296 × 68 px`, `rx = 34`, optically centered inside front pane (`87 px` left/right margins), **no inner dot** |
| Page content lines | Two subtle rounded bars (`214 × 32` and `144 × 32`, `rx = 16`) omitted in the micro favicon |
| Tile shadow filter | `feDropShadow dx="0" dy="22" stdDeviation="24"` (`0.18` stable, `0.14` preview/dev) |

### Safe-Zone Scaling

| Variant | Scale | Max Radius from Center | Target Safe-Zone Radius |
| :--- | :--- | :--- | :--- |
| Primary (`fetch-icon-*.svg`) | `1.00×` | `312.0 px` | `512.0 px` (tile edge) |
| Small (`fetch-icon-*-small.svg`, 48 px) | `1.06×` | `330.7 px` | `512.0 px` (tile edge) |
| Micro (`fetch-favicon-*.svg`, 24 px) | `1.12×` | `349.4 px` | `512.0 px` (tile edge) |
| Android Adaptive Foreground | `0.80×` | `249.6 px` | `312.9 px` (`66 / 108 dp` Android safe circle) |
| Android Adaptive Monochrome | `0.80×` | `249.6 px` | `312.9 px` (`66 / 108 dp` Android safe circle) |
| PWA Maskable | `0.96×` | `299.5 px` | `409.6 px` (`80%` W3C safe circle) |

---

## 2. Channel Palettes

| Channel | Official | Stops (`0% / 55% / 100%`) | Vector | Shadow |
| :--- | :--- | :--- | :--- | :--- |
| **Stable (Royal Iris)** | `true` | `#5B55E6` → `#3E37BD` → `#241F7D` | Diagonal (`0,0 → 1024,1024`) | `#15124A` @ `0.18` |
| **Preview (Shared)** | `true` | `#8C68FF` → `#6044CF` → `#3B2AA6` | Horizontal (`0,512 → 1024,512`) | `#231457` @ `0.14` |
| **Dev (Shared)** | `false` | `#9AD6FA` → `#69B3F4` → `#3C86EC` | Diagonal (`0,0 → 1024,1024`) | `#225E92` @ `0.14` |

### Royal Iris (Stable) Metrics
* **Start (`0%`):** `#5B55E6` · `OKLCH(0.54, 0.21, 278°)`
* **Mid (`55%`):** `#3E37BD` · `OKLCH(0.44, 0.20, 277°)`
* **End (`100%`):** `#241F7D` · `OKLCH(0.32, 0.15, 276°)`
* **Contrast:** Mid vs. cream front pane (`#F5F2EB`) = `7.56:1` (AAA); mid vs. warm white (`#FBF8F1`) = `8.0:1` (AAA); top stop vs. dark surface (`#121318`) = `3.4:1`.
* **Dev contrast adjustment:** All shared Dev tokens are preserved verbatim in `dev/fetch-dev-tokens.json`. For the floating pill against the light `#F3FAFF` front pane, a deeper slice of the same blue ramp (`#69B3F4 → #4A95EE → #2B72D6`) is used, and the 24 px micro pill uses `#1B4973` (`8.01:1`).

---

## 3. Android Notes & Wordmarks

* **Adaptive icons:** Import `fetch-adaptive-background-{ch}.svg` and `fetch-adaptive-foreground-{ch}.svg` into Android Studio's Image Asset Studio (or `resvg` / `vd-tool`). Note that Android VectorDrawable strips `<filter>`/`feDropShadow`, while the explicit interlayer shadow rect between the two panes remains intact.
* **Themed icons (Android 13+):** `shared/fetch-adaptive-monochrome.svg` uses pure boolean-subtracted `<path fill-rule="evenodd">` silhouettes (a `20 px` negative-space gap between panes plus a punched-out pill) with **no** `<mask>`, `<clipPath>`, `<filter>`, or gradients — ready for direct Android Studio Vector Asset Studio import.
* **Wordmarks (not yet generated):** Because `dial-brand-source.zip` only included the 21 channel files and `Manrope-ExtraBold.ttf` was not available in the build environment, no outlined wordmark or lockup SVGs were generated with a substitute font. Drop in `Manrope-ExtraBold.ttf` to generate them.
