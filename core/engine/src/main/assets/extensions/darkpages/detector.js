"use strict";

// Tells whether a page is dark by itself. Ported from Dark Reader 4.9.137's
// src/inject/detector.ts, which its published engine leaves out (MIT License, see
// darkreader/LICENSE). That version reads a theme declared in markup before looking at any
// style: Firefox paints a page unstyled if layout is forced before its stylesheets load.
globalThis.fetchDarkTheme ??= (() => {
  const SCHEME = 'meta[name="color-scheme"]';
  const CELL = 256;
  const MAX_CELLS = 4;
  // What Dark Reader makes of white: a background it has not let go of yet.
  const DARKENED_WHITE = "24,26,27";

  let stopWaiting = () => {};

  // Computed colors are always rgb() or rgba(), but for the newer color spaces.
  function parse(color) {
    const parts = /^rgba?\(([^)]+)\)$/.exec(color)?.[1].split(/[\s,/]+/).map(Number);
    if (!parts || parts.length < 3 || parts.some(Number.isNaN)) {
      return null;
    }
    const [r, g, b, a = 1] = parts;
    return { r, g, b, a };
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

  function looksDark() {
    const rootStyle = getComputedStyle(document.documentElement);
    if (rootStyle.filter.includes("invert(1)") || rootStyle.colorScheme === "dark") {
      return true;
    }
    const stepX = Math.floor(innerWidth / Math.min(MAX_CELLS, Math.ceil(innerWidth / CELL)));
    const stepY = Math.floor(innerHeight / Math.min(MAX_CELLS, Math.ceil(innerHeight / CELL)));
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
        } else {
          const text = parse(style.color);
          if (!text || lightness(text) < 0.4) {
            return false;
          }
        }
      }
    }
    const root = parse(rootStyle.backgroundColor);
    const body = document.body ? parse(getComputedStyle(document.body).backgroundColor) : { r: 0, g: 0, b: 0, a: 0 };
    if (!root || !body) {
      return false;
    }
    if (root.a === 0 && body.a === 0) {
      const text = parse(rootStyle.color);
      if (text) {
        return lightness(text) > 0.5;
      }
    }
    const behind = 1 - root.a + root.a * lightness(root);
    return (1 - body.a) * behind + body.a * lightness(body) < 0.5;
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
