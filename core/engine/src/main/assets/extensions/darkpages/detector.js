"use strict";

// Tells whether a page is dark by itself. Ported from Dark Reader 4.9.138's
// src/inject/detector.ts, which its published engine leaves out (MIT License, see
// darkreader/LICENSE). It reads a theme declared in markup before looking at any
// style: Firefox paints a page unstyled if layout is forced before its stylesheets load.
globalThis.fetchDarkTheme ??= (() => {
  const SCHEME = 'meta[name="color-scheme"]';
  const CELL = 256;
  const MAX_CELLS = 4;
  // What Dark Reader makes of white: a background it has not let go of yet.
  const DARKENED_WHITE = "24,26,27";

  let stopWaiting = () => {};

  // Linear light in each space to linear sRGB, by rows. Lab and LCH are relative to D50.
  const FROM_P3 = [1.2249402, -0.2249402, 0, -0.0420570, 1.0420570, 0, -0.0196376, -0.0786361, 1.0982736];
  const FROM_D65 = [3.2409699, -1.5373832, -0.4986108, -0.9692436, 1.8759675, 0.0415551, 0.0556301, -0.2039770, 1.0569715];
  const FROM_D50 = [3.1341359, -1.6173864, -0.4906620, -0.9787955, 1.9162544, 0.0334427, 0.0719554, -0.2289768, 1.4053860];
  const FROM_LMS = [4.0767416, -3.3077116, 0.2309699, -1.2684380, 2.6097574, -0.3413194, -0.0041961, -0.7034186, 1.7076147];

  const times = (m, [x, y, z]) => [0, 3, 6].map(row => m[row] * x + m[row + 1] * y + m[row + 2] * z);
  const toLinear = v => (Math.abs(v) <= 0.04045 ? v / 12.92 : Math.sign(v) * ((Math.abs(v) + 0.055) / 1.055) ** 2.4);
  const fromLinear = v => (v <= 0.0031308 ? v * 12.92 : 1.055 * v ** (1 / 2.4) - 0.055);

  function fromLab([l, a, b]) {
    const y = (l + 16) / 116;
    const [fx, fy, fz] = [y + a / 500, y, y - b / 200].map(f => (f > 6 / 29 ? f ** 3 : (f - 4 / 29) * (108 / 841)));
    return times(FROM_D50, [fx * 0.9642957, fy, fz * 0.8251046]);
  }

  const fromOklab = ([l, a, b]) =>
    times(FROM_LMS, [
      (l + 0.3963378 * a + 0.2158038 * b) ** 3,
      (l - 0.1055613 * a - 0.0638542 * b) ** 3,
      (l - 0.0894842 * a - 1.2914855 * b) ** 3,
    ]);

  const fromPolar = ([l, chroma, hue]) => {
    const angle = (hue * Math.PI) / 180;
    return [l, chroma * Math.cos(angle), chroma * Math.sin(angle)];
  };

  // Each takes a color's three numbers, as Gecko computes them, to linear sRGB.
  const SPACES = new Map([
    ["oklab", fromOklab],
    ["oklch", color => fromOklab(fromPolar(color))],
    ["lab", fromLab],
    ["lch", color => fromLab(fromPolar(color))],
    ["srgb", color => color.map(toLinear)],
    ["srgb-linear", color => color],
    ["display-p3", color => times(FROM_P3, color.map(toLinear))],
    ["xyz-d65", color => times(FROM_D65, color)],
    ["xyz-d50", color => times(FROM_D50, color)],
  ]);

  // Gecko computes the older formats to rgb() or rgba() and keeps the newer ones as they are, as
  // in oklch(0.2 0.01 70 / 0.5) or color(srgb 0.1 none 0.1). Dark Reader paints those on a canvas and
  // reads the pixel back, which protection from fingerprinting may alter: here they are converted.
  // null for anything else, such as rec2020 or an hsl() with a part missing, which themes hardly use.
  function parse(color) {
    const legacy = /^rgba?\(([^)]+)\)$/.exec(color)?.[1].split(/[\s,/]+/).map(Number);
    if (legacy) {
      const [r, g, b, a = 1] = legacy;
      return legacy.length < 3 || legacy.some(Number.isNaN) ? null : { r, g, b, a };
    }
    const [, space, rest] = /^(?:color\()?([\w-]+)[\s(]([^()]+)\)$/.exec(color) ?? [];
    const parts = rest?.trim().split(/[\s/]+/).map(part => (part === "none" ? 0 : Number(part)));
    if (!SPACES.has(space) || parts.length < 3 || !parts.every(Number.isFinite)) {
      return null;
    }
    const [r, g, b] = SPACES.get(space)(parts.slice(0, 3)).map(v => 255 * fromLinear(Math.min(1, Math.max(0, v))));
    return { r, g, b, a: parts[3] ?? 1 };
  }

  const lightness = ({ r, g, b }) => (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;

  // null when the markup does not say.
  function declaredDark() {
    const scheme = document.querySelector(SCHEME)?.content.trim().toLowerCase();
    if (scheme === "dark" || scheme === "only dark") {
      return true;
    }
    if (scheme === "light" || scheme === "only light") {
      return false;
    }
    const root = document.documentElement;
    const dark =
      root.classList.contains("dark") ||
      document.body?.classList.contains("dark") ||
      root.dataset.theme?.toLowerCase() === "dark";
    return dark ? true : null;
  }

  // What shows where nothing else is painted. false when its colors cannot be read.
  function hasDarkBackground(rootStyle) {
    const root = parse(rootStyle.backgroundColor);
    const body = document.body ? parse(getComputedStyle(document.body).backgroundColor) : { r: 0, g: 0, b: 0, a: 0 };
    if (!root || !body) {
      return false;
    }
    if (root.a === 0 && body.a === 0) {
      const text = parse(rootStyle.color);
      return text !== null && lightness(text) > 0.5;
    }
    const behind = 1 - root.a + root.a * lightness(root);
    return (1 - body.a) * behind + body.a * lightness(body) < 0.5;
  }

  function looksDark() {
    const rootStyle = getComputedStyle(document.documentElement);
    if (rootStyle.filter.includes("invert(1)") || rootStyle.colorScheme === "dark") {
      return true;
    }
    const stepX = Math.floor(innerWidth / Math.min(MAX_CELLS, Math.ceil(innerWidth / CELL)));
    const stepY = Math.floor(innerHeight / Math.min(MAX_CELLS, Math.ceil(innerHeight / CELL)));
    const isBackgroundDark = hasDarkBackground(rootStyle);
    const seen = new Set();
    for (let y = Math.floor(stepY / 2); y < innerHeight; y += stepY) {
      for (let x = Math.floor(stepX / 2); x < innerWidth; x += stepX) {
        const element = document.elementFromPoint(x, y);
        if (!element || seen.has(element) || element.localName === "img") {
          continue;
        }
        seen.add(element);
        const style = getComputedStyle(element);
        const background = parse(style.backgroundColor);
        if (!background || `${background.r},${background.g},${background.b}` === DARKENED_WHITE) {
          return false;
        }
        if (background.a === 1) {
          if (lightness(background) > 0.6) {
            return false;
          }
        } else if (!isBackgroundDark) {
          const text = parse(style.color);
          if (!text || lightness(text) < 0.4) {
            return false;
          }
        }
      }
    }
    return isBackgroundDark;
  }

  // Looks past Dark Reader's own styles, which are off only while the page is read.
  function isDark() {
    const declared = declaredDark();
    if (declared !== null) {
      return declared;
    }
    const added = Array.from(document.styleSheets)
      .filter(sheet => sheet.ownerNode?.classList?.contains("darkreader"))
      .concat(
        Array.from(document.adoptedStyleSheets || []).filter(sheet =>
          sheet.cssRules?.[0]?.selectorText?.startsWith("#__darkreader"),
        ),
      );
    added.forEach(sheet => (sheet.disabled = true));
    try {
      return looksDark();
    } finally {
      added.forEach(sheet => (sheet.disabled = false));
    }
  }

  function hasStyle() {
    return (
      document.querySelector(SCHEME) !== null ||
      Boolean(document.documentElement.style.backgroundColor || document.body?.style.backgroundColor) ||
      Array.from(document.styleSheets).some(
        sheet => sheet.ownerNode && !sheet.ownerNode.classList?.contains("darkreader"),
      )
    );
  }

  function canTell() {
    const body = document.body;
    if (!body) {
      return false;
    }
    if (declaredDark() !== null) {
      return true;
    }
    return (
      body.childElementCount > 0 &&
      body.scrollHeight >= 32 &&
      body.clientHeight >= 32 &&
      hasStyle() &&
      Array.from(body.children).some(child => !["script", "style", "link"].includes(child.localName))
    );
  }

  // Calls back once, when the page has something to go by.
  function detect(callback) {
    stop();
    const done = () => {
      stop();
      callback(isDark());
    };
    if (document.readyState === "complete" || canTell()) {
      done();
      return;
    }
    const observer = new MutationObserver(() => {
      if (canTell()) {
        done();
      }
    });
    const onReadyState = () => {
      if (document.readyState === "complete") {
        done();
      }
    };
    observer.observe(document.documentElement, { childList: true });
    document.addEventListener("readystatechange", onReadyState);
    stopWaiting = () => {
      observer.disconnect();
      document.removeEventListener("readystatechange", onReadyState);
    };
  }

  // For a site whose dark theme is known by a class or attribute, which it may set at any time.
  function follow({ target, match }, callback) {
    stop();
    const selector = match.join(", ");
    if (!target || !selector) {
      return;
    }
    let last = false;
    let followed = null;
    const check = () => {
      const dark = followed.matches(selector);
      if (dark !== last) {
        last = dark;
        callback(dark);
      }
    };
    const attributes = new MutationObserver(check);
    const find = () => {
      const element = document.querySelector(target);
      if (!element) {
        return false;
      }
      followed = element;
      attributes.observe(element, { attributes: true });
      check();
      return true;
    };
    const tree = new MutationObserver(() => {
      if (find()) {
        tree.disconnect();
      }
    });
    if (!find()) {
      tree.observe(document.documentElement, { childList: true, subtree: true });
    }
    stopWaiting = () => {
      attributes.disconnect();
      tree.disconnect();
    };
  }

  function stop() {
    stopWaiting();
    stopWaiting = () => {};
  }

  return { detect, follow, stop };
})();
