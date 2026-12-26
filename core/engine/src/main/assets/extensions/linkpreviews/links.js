"use strict";

// Tells the app that the user tapped a link, in place of following it, so that Fetch can preview
// where it leads (LinkPreviewHelper.kt). The engine's own question before a load does not say
// whether a link, a form or a script started it, so this looks at the tap itself: only an ordinary
// tap on an ordinary link, which nothing in the page has dealt with, is held back. Whatever else
// leads somewhere (a form, a script, a redirect, a reload, a download) never comes by here.
//
// But for one thing a page does with a tap itself: it calls it off and opens the link's address with
// `window.open(link.href, "_blank", "noopener")`. The page asks for a window it can never hear from, so it is no
// sign-in that reports back, and only the call says so: GeckoView passes that on to nobody. So for the length of a tap
// `window.open` is watched (`watchOpen`), and such a call is taken for the link. Every other goes to the engine as it is.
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
  /** What is no card with a link in it, nor in one: a button by another name, and what a page or a form is in. */
  const NO_CARD = "[role=button], [role=menuitem], [role=tab], html, body, main, form";
  /** Of what shows of the page. Anything taller is a part of the page rather than a card in it. */
  const CARD_HEIGHT = 0.75;
  /** All that such a window may ask for: with a size or a place it is a popup, which is something else to a page. */
  const ALONE = /^(noopener|noreferrer)(=(1|yes))?$/;

  const isFrame = window !== window.top;
  if (isFrame && !isPagesOwn()) {
    return;
  }

  let port = null;
  let links = "off";
  let site = location.hostname.replace(/^www\./, "");
  /** Gives the page its `window.open` back, after a tap. */
  let unwatch = () => {};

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

  /** Whether the page may have links handed over at all. */
  function isAsked() {
    return port !== null && links !== "off" && (!isFrame || links === "tabs");
  }

  function isOrdinary(event) {
    return event.isTrusted && event.button === 0 && !event.ctrlKey && !event.metaKey && !event.shiftKey && !event.altKey;
  }

  /** The link `event` is a tap on, or null if it is anything but an ordinary tap on one. */
  function tappedLink(event) {
    if (!isOrdinary(event)) {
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

  /**
   * The links that a tap on `path` can be for when a script opens one: the one under the finger, or those in the card
   * around it, as the whole of a card often does what its link does. None for a tap on a control. In a preview only the
   * first counts: following it there takes the page away, which something that is no link may be waiting for.
   */
  function* linksFor(path) {
    for (const node of path) {
      if (node instanceof HTMLAnchorElement || node instanceof HTMLAreaElement) {
        if (node.href && !node.isContentEditable) {
          yield node;
        }
        return;
      }
      if (!(node instanceof Element)) {
        continue;
      }
      if (node.matches(CONTROLS) || node.matches(NO_CARD)) {
        return;
      }
      if (links !== "tabs") {
        if (node.getBoundingClientRect().height > window.innerHeight * CARD_HEIGHT) {
          return;
        }
        yield* node.querySelectorAll("a[href]");
      }
    }
  }

  /** The one of them that leads to `url`, or null. */
  function linkOpened(path, url) {
    for (const link of linksFor(path)) {
      if (link.href === url) {
        return link;
      }
    }
    return null;
  }

  /** Whether the page's `call` is still the engine's own, by its `name`: a Proxy or a bound function shows none there. */
  function isEngines(call, name) {
    return new RegExp(`^function ${name}\\(\\)\\s*\\{\\s*\\[native code\\]\\s*\\}$`).test(Function.prototype.toString.call(call));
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

  /**
   * All of `link`, or where the tap was if it has no box of its own, as with `display: contents` and image maps, or is
   * out of sight in its card.
   */
  function placeOf(link, { clientX, clientY }) {
    const box = link.getBoundingClientRect();
    const isInSight = box.bottom > 0 && box.right > 0 && box.top < window.innerHeight && box.left < window.innerWidth;
    return isInSight && box.right > box.left && box.bottom > box.top
      ? box
      : { left: clientX, top: clientY, right: clientX, bottom: clientY };
  }

  /** What to tell the app of `link`, or null to leave it to the engine. */
  function previewOf(link, event) {
    const base = document.querySelector("base[target]");
    const target = (link.hasAttribute("target") ? link.target : (base?.target ?? "")).toLowerCase();
    // A window by name is one the page goes on with, as is one that can reach back to it.
    if ((target !== "_blank" && !HERE.includes(target)) || link.relList.contains("opener")) {
      return null;
    }
    // The engine follows any other in its place.
    if (links === "tabs" && target !== "_blank") {
      return null;
    }
    // A link with a policy of its own is only sure to be kept to by saying nothing.
    const referrer = !link.relList.contains("noreferrer") && !link.hasAttribute("referrerpolicy");
    return previewAt(link, event, { newWindow: target === "_blank", referrer });
  }

  /** The same for a `link` that opens in a new window or not, whichever way it says so. */
  function previewAt(link, event, { newWindow, referrer }) {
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
    // Without its page the load is no longer one within the site, whose strictest cookies would stay behind: there
    // the engine follows it.
    if (!inPreview && (links === "other" || !referrer) && isSameSite(url.hostname)) {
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
      newWindow,
      // The engine would open a window instead, so in a preview such a link says where it was rather than lose them.
      referrer: referrer || (inPreview && isSameSite(url.hostname)),
      // Where it is in what shows of the page, whose width says how large a pixel is.
      left: box.left - view.offsetLeft,
      top: box.top - view.offsetTop,
      right: box.right - view.offsetLeft,
      bottom: box.bottom - view.offsetTop,
      width: view.width,
    };
  }

  /** What to tell the app of the page's call `open(...values)` during `event`, or null if it is any but the one above. */
  function previewOfOpen(values, path, event) {
    // One by one, as taking the list apart would run the page's iterator.
    const address = values[0];
    const target = values[1] ?? "_blank";
    const features = values[2];
    if (typeof address !== "string" || typeof target !== "string" || typeof features !== "string") {
      return null;
    }
    const asked = features.toLowerCase().split(/[\s,]+/).filter(Boolean);
    if (target.toLowerCase() !== "_blank" || !asked.length || !asked.every(it => ALONE.test(it))) {
      return null;
    }
    const link = linkOpened(path, new URL(address, document.baseURI).href);
    const referrer = !asked.some(it => it.startsWith("noreferrer"));
    return link && previewAt(link, event, { newWindow: true, referrer });
  }

  /**
   * Has the page's `window.open` come by here until it is done with the tap `event`. The page may keep what it finds there, and
   * calling into a script whose extension is gone throws, so it is a Proxy of the page's own world that loses its trap
   * at the end and then does what the original does (as in devconsole/page.js).
   */
  function watchOpen(event) {
    const page = window.wrappedJSObject;
    const original = page.open;
    // Replaced by the page or an ad blocker, it is theirs to decide on.
    if (!isEngines(original, "open") || !isEngines(page.Proxy, "Proxy")) {
      return;
    }
    const path = event.composedPath();
    // As the page has it: through the engine's view of it, the trap could not be taken out again.
    const handler = XPCNativeWrapper.unwrap(cloneInto({}, window));
    let isFirst = true;
    const trap = (target, self, values) => {
      // One preview is all that a tap can open: a page that opens more has them in tabs. And only while the page has the
      // tap, as the engine follows the link right after.
      const isTaps = isFirst && event.eventPhase !== Event.NONE;
      isFirst = false;
      try {
        const preview = isTaps && isAsked() ? previewOfOpen(XPCNativeWrapper.unwrap(values), path, event) : null;
        if (preview) {
          port.postMessage(preview);
          // A page that would have the link followed as well has it in the preview already.
          event.preventDefault();
          // As ever with `noopener`.
          return null;
        }
      } catch {
        // No address, an app that is gone, or a page that has changed what this goes by: the engine knows what to do.
      }
      return Reflect.apply(XPCNativeWrapper.unwrap(target), XPCNativeWrapper.unwrap(self), XPCNativeWrapper.unwrap(values));
    };
    exportFunction(trap, handler, { defineAs: "apply" });
    const proxy = new page.Proxy(original, handler);
    page.open = proxy;
    unwatch = () => {
      unwatch = () => {};
      delete handler.apply;
      if (page.open === proxy) {
        page.open = original;
      }
    };
    setTimeout(unwatch);
  }

  function onTap(event) {
    if (event.defaultPrevented || !isAsked()) {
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
    event => {
      window.removeEventListener("click", onTap);
      window.addEventListener("click", onTap, { once: true });
      if (isAsked() && isOrdinary(event)) {
        try {
          // The last tap's, if this one is quicker than the timer.
          unwatch();
          if (!linksFor(event.composedPath()).next().done) {
            watchOpen(event);
          }
        } catch {
          // A page that has locked its window keeps it as it is.
        }
      }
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
