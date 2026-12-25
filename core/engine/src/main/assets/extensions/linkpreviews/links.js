"use strict";

// Tells the app that the user tapped a link, in place of following it, so that Fetch can preview
// where it leads (LinkPreviewHelper.kt). The engine's own question before a load does not say
// whether a link, a form or a script started it, so this looks at the tap itself: only an ordinary
// tap on an ordinary link, which nothing in the page has dealt with, is held back. Whatever else
// leads somewhere (a form, a script, a redirect, a reload, a download) never comes by here.
//
// The app says which links to preview, for each page and at any time. Until it has, and once it is
// gone, links work as ever. It treats what this sends as the page's word, not as trusted input.
//
// In a preview itself the app asks for "tabs": the links for a new tab, which open in the preview. A window
// that the page may stay in touch with is no such link, and GeckoView does not say which of the two it is
// asked for. So whatever this leaves alone there is taken for such a window. Only then do frames take part, and only
// the page's own: what follows a link here leads the whole preview on, which a frame may not be allowed to.
//
// Bump the manifest's version with any change in this directory, or installed copies stay.
(() => {
  const APP = "org.iloni.fetch.linkpreviews";

  /** Controls that keep a tap to themselves although a link is around them. */
  const CONTROLS = "button, input, select, textarea, label, summary, audio, video";
  const HERE = ["", "_self", "_top", "_parent"];

  const isFrame = window !== window.top;
  if (isFrame && !isPagesOwn()) {
    return;
  }

  let port = null;
  let links = "off";
  let site = location.hostname.replace(/^www\./, "");

  function connect() {
    port?.disconnect();
    links = "off";
    const connected = browser.runtime.connectNative(APP);
    port = connected;
    connected.onMessage.addListener(message => {
      if (port === connected) {
        links = message.links;
      }
    });
    connected.onDisconnect.addListener(() => {
      if (port === connected) {
        port = null;
        links = "off";
      }
    });
  }

  /** The link `event` is a tap on, or null if it is anything but an ordinary tap on one. */
  function tappedLink(event) {
    if (!event.isTrusted || event.button !== 0) {
      return null;
    }
    if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) {
      return null;
    }
    for (const node of event.composedPath()) {
      if (node instanceof HTMLAnchorElement || node instanceof HTMLAreaElement) {
        return node.href && !node.isContentEditable ? node : null;
      }
      if (node instanceof Element && node.matches(CONTROLS)) {
        return null;
      }
    }
    return null;
  }

  function isSameSite(host) {
    return host === site || host.endsWith(`.${site}`);
  }

  /**
   * Whether this frame is of the page's origin, as are those around it, with no sandbox to keep it from opening windows.
   * One of another site's cannot tell whether it has one: that is the engine's to say.
   */
  function isPagesOwn() {
    try {
      for (let view = window; view !== view.top; view = view.parent) {
        if (view.parent.origin !== window.origin || view.frameElement.hasAttribute("sandbox")) {
          return false;
        }
      }
      return true;
    } catch {
      return false;
    }
  }

  /** All of `link`, or where the tap was if it has no box of its own, as with `display: contents` and image maps. */
  function placeOf(link, { clientX, clientY }) {
    const box = link.getBoundingClientRect();
    return box.right > box.left && box.bottom > box.top
      ? box
      : { left: clientX, top: clientY, right: clientX, bottom: clientY };
  }

  /** What to tell the app of `link`, or null to leave it to the engine. */
  function previewOf(link, event) {
    const inPreview = links === "tabs";
    if (link.hasAttribute("download")) {
      return null;
    }
    const url = new URL(link.href);
    if (url.protocol !== "https:" && url.protocol !== "http:") {
      return null;
    }
    // Within the document, or the document over again.
    if (!inPreview && url.href.split("#")[0] === location.href.split("#")[0]) {
      return null;
    }
    // A link with a policy of its own is only sure to be kept to by saying nothing. Without its page the load is
    // no longer one within the site, whose strictest cookies would stay behind: there the engine follows it.
    let referrer = !link.relList.contains("noreferrer") && !link.hasAttribute("referrerpolicy");
    if (inPreview) {
      // The engine would open a window instead, so here such a link says where it was rather than lose them.
      referrer ||= isSameSite(url.hostname);
    } else if ((links === "other" || !referrer) && isSameSite(url.hostname)) {
      return null;
    }
    const base = document.querySelector("base[target]");
    const target = (link.hasAttribute("target") ? link.target : (base?.target ?? "")).toLowerCase();
    // A window by name is one the page goes on with, as is one that can reach back to it.
    if ((target !== "_blank" && !HERE.includes(target)) || link.relList.contains("opener")) {
      return null;
    }
    // The engine follows any other in its place.
    if (inPreview && target !== "_blank") {
      return null;
    }
    const view = window.visualViewport;
    const boxes = Array.from(link.getClientRects());
    const box =
      boxes.find(
        ({ left, top, right, bottom }) =>
          event.clientX >= left && event.clientX <= right && event.clientY >= top && event.clientY <= bottom,
      ) ?? placeOf(link, event);
    return {
      url: url.href,
      newWindow: target === "_blank",
      referrer,
      // Where it is in what shows of the page, whose width says how large a pixel is.
      left: box.left - view.offsetLeft,
      top: box.top - view.offsetTop,
      right: box.right - view.offsetLeft,
      bottom: box.bottom - view.offsetTop,
      width: view.width,
    };
  }

  function onTap(event) {
    if (event.defaultPrevented || !port || links === "off" || (isFrame && links !== "tabs")) {
      return;
    }
    const link = tappedLink(event);
    const preview = link && previewOf(link, event);
    if (!preview) {
      return;
    }
    port.postMessage(preview);
    event.preventDefault();
  }

  // Anew for each tap, so that it is the last to hear of it, after every listener the page has by
  // then: a page that handles the tap itself has called it off, or kept it to itself.
  window.addEventListener(
    "click",
    () => {
      window.removeEventListener("click", onTap);
      window.addEventListener("click", onTap, { once: true });
    },
    { capture: true },
  );

  // Going back can show a page as it was left, whose port closed with it.
  window.addEventListener("pageshow", event => {
    if (event.persisted) {
      connect();
    }
  });

  connect();
  browser.runtime.sendMessage({ host: location.hostname }).then(
    name => {
      site = name || site;
    },
    () => {},
  );
})();
