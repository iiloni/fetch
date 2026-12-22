"use strict";

// Darkens this document, or leaves it be: background.js puts the settings and Dark Reader's
// engine in front of it. A page is darkened from its very start and let go again if it turns out
// to be dark by itself; a frame does as the page around it.
(() => {
  const given = globalThis.fetchDarkPages;
  delete globalThis.fetchDarkPages;
  if (globalThis.fetchDarkPagesUpdate) {
    // Injected twice, as the settings changed: the engine that has the page keeps it, and
    // answers its own requests again.
    chrome.runtime.sendMessage = globalThis.fetchBridge.ask;
    globalThis.fetchDarkPagesUpdate(given.settings);
    return;
  }

  const { send, listen } = globalThis.fetchBridge;
  const engine = globalThis.DarkReader;
  const detector = globalThis.fetchDarkTheme;
  const isPage = window === window.top;
  const isWeb = location.protocol === "https:" || location.protocol === "http:";
  if (!given || !engine || (isPage && !isWeb)) {
    return;
  }

  globalThis.fetchBridge.ask = chrome.runtime.sendMessage;

  let settings = given.settings;
  let fix = given.common;
  let isDarkened = false;
  // The fix the engine last ran with: it starts over each time it is asked.
  let painted = null;
  // Counts what was asked of this document, so an answer that comes late is dropped.
  let turn = 0;

  // Nothing is read from the device or its network for a page from elsewhere, since what is
  // read ends up in the page's own styles. The engine reads the page's own site by itself, and
  // such an address can lead elsewhere, so this stands in for the fetch it calls too.
  const load = globalThis.fetch;
  globalThis.fetch = async (url, options) => {
    if (isReadable(url)) {
      const response = await load(url, options);
      if (isReadable(response.url || url)) {
        return response;
      }
    }
    throw new Error("Not read for this page");
  };

  // Sheets on other sites are read for the engine here, as the page itself cannot. Without cookies.
  engine.setFetchMethod(async url => {
    const response = await globalThis.fetch(url, { credentials: "omit", cache: "force-cache" });
    if (!/^(text\/css|image\/)/i.test(response.headers.get("content-type") || "")) {
      throw new Error("Not read for this page");
    }
    return response;
  });

  function isReadable(address) {
    const url = new URL(address, location.href);
    if (url.protocol === "data:" || url.protocol === "blob:") {
      return true;
    }
    const isAllowed = url.protocol === "https:" || (url.protocol === "http:" && location.protocol !== "https:");
    return isAllowed && (url.hostname === location.hostname || !isLocal(url.hostname));
  }

  // The names and addresses isLocalHost (PageIconMessages.kt) refuses. URL has already
  // put any spelling of an IPv4 address into four plain numbers.
  function isLocal(hostname) {
    const name = hostname.toLowerCase().replace(/\.$/, "");
    if (name.startsWith("[")) {
      return /^\[(::|f[cd]|fe[89ab])/.test(name);
    }
    if (!name.includes(".") || /\.(localhost|local|localdomain|lan|home|home\.arpa|internal|intranet|private|corp)$/.test(name)) {
      return true;
    }
    return /^(0|10|127|169\.254|192\.168|172\.(1[6-9]|2\d|3[01])|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7]))\.[\d.]+$/.test(name);
  }

  function paint() {
    if (isDarkened && painted === fix) {
      return;
    }
    engine.enable({}, fix);
    painted = fix;
    isDarkened = true;
  }

  function letGo() {
    if (isDarkened) {
      engine.disable();
    }
    isDarkened = false;
  }

  function settle(darken) {
    if (darken) {
      paint();
    } else {
      letGo();
    }
    if (isPage) {
      send({ type: "page", darken }).catch(() => {});
    }
  }

  const isWanted = () => settings.sites[location.origin] ?? settings.enabled;

  async function decide() {
    const mine = ++turn;
    detector.stop();
    if (!isPage) {
      // Most likely as every page; the page around it has the last word.
      if (settings.enabled) {
        paint();
      }
      const darken = await send({ type: "frame" }).catch(() => false);
      if (mine === turn) {
        follow(darken);
      }
      return;
    }
    if (!isWanted()) {
      settle(false);
      return;
    }
    paint();
    const site = await send({ type: "about", url: location.href }).catch(() => null);
    if (mine !== turn) {
      return;
    }
    if (site?.fix) {
      fix = site.fix;
    }
    // Asked for on this very site, a list has no say; what the page shows still does.
    const isKnownDark = site?.isDark && settings.sites[location.origin] !== true;
    const hint = site?.hint;
    if (isKnownDark || (hint?.systemTheme && matchMedia("(prefers-color-scheme: dark)").matches)) {
      settle(false);
      return;
    }
    settle(true);
    if (hint?.noDarkTheme) {
      return;
    }
    if (hint?.match.length) {
      detector.follow(hint, isDark => settle(!isDark));
    } else {
      detector.detect(isDark => {
        if (isDark) {
          settle(false);
        }
      });
    }
  }

  function follow(darken) {
    if (darken) {
      paint();
    } else {
      letGo();
    }
  }

  // Another site's choice changing is nothing to this page. A frame hears from the page.
  function update(next) {
    const wasWanted = isWanted();
    settings = next;
    if (isPage && isWanted() !== wasWanted) {
      decide();
    }
  }
  globalThis.fetchDarkPagesUpdate = update;

  listen(message => {
    switch (message?.type) {
      case "settings":
        update(message.settings);
        return undefined;
      case "isDarkened":
        return isPage ? Promise.resolve(isDarkened) : undefined;
      case "frame":
        if (!isPage) {
          turn++;
          follow(message.darken);
        }
        return undefined;
      default:
        return undefined;
    }
  });

  window.addEventListener("pageshow", event => {
    if (event.persisted) {
      send({ type: "settings" }).then(update, () => {});
    }
  });

  decide();
})();
