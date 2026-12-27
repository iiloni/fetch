"use strict";

// Tells the app which icons the page declares. It only reads <link rel="icon"> and its kin:
// it fetches nothing, changes nothing in the page and is given nothing back. The app
// (PageIconMessages.kt) treats what it sends as the page's word, not as trusted input.
// Bump the manifest's version with any change here, or installed copies keep the old script.
(() => {
  const APP = "org.iloni.fetch.favicons";
  const MAX_ICONS = 32;
  let last = null;

  function declaredIcons() {
    const links = document.querySelectorAll('link[rel~="icon" i], link[rel^="apple-touch-icon" i]');
    return Array.from(links)
      .filter(link => link.href)
      .slice(0, MAX_ICONS)
      .map(link => ({
        href: link.href,
        rel: link.rel,
        sizes: link.getAttribute("sizes") || "",
        type: link.type || "",
        media: link.media || "",
      }));
  }

  function report(icons) {
    const key = JSON.stringify(icons);
    if (key === last) {
      return;
    }
    last = key;
    browser.runtime.sendNativeMessage(APP, { icons }).catch(() => {});
  }

  if (document.readyState === "complete") {
    report(declaredIcons());
  } else {
    // Early when the page's markup has them; again once scripts may have added or changed them.
    const early = declaredIcons();
    if (early.length) {
      report(early);
    }
    window.addEventListener("load", () => report(declaredIcons()), { once: true });
  }

  // Back to a page kept in memory runs no script anew.
  window.addEventListener("pageshow", event => {
    if (event.persisted) {
      last = null;
      report(declaredIcons());
    }
  });
})();
