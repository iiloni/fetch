"use strict";

// PROTOTYPE (FET-242). Tells the app of the bar that a page fixes to the bottom of the screen, and has that bar's color go on
// below it. Only a clear case counts: `position: fixed`, as wide as the page, not tall, with a background of its own, nothing to type
// in, no dialog, and the same for a while. Everything else is no bar. Pages in frames are not looked at.
//
// The app (PageFootHelper.kt) treats what it sends as the page's word. Bump the manifest's version with any change here, or
// installed copies keep the old script.
(() => {
  const APP = "org.iloni.fetch.pagefoot";
  const MIN_HEIGHT = 32;
  const MAX_HEIGHT = 96;
  const SETTLED_MS = 300;
  // How far below the bar its color goes: further than the app's own bar and the system's reach.
  const BELOW = 240;
  const NO_BAR = /cookie|consent|gdpr|banner|toast|snackbar/i;

  let bar = null;
  let shadow = "";
  let last = "";
  let seen = "";
  let timer = 0;
  let isOn = false;
  const port = browser.runtime.connectNative(APP);

  function background(element) {
    const style = getComputedStyle(element);
    const parts = style.backgroundColor.match(/[\d.]+/g);
    if (!parts || !/^rgb/.test(style.backgroundColor)) {
      return null;
    }
    return parts.length < 4 || Number(parts[3]) >= 0.5 ? style.backgroundColor : null;
  }

  function measure(element) {
    const box = element.getBoundingClientRect();
    const fits =
      box.height >= MIN_HEIGHT && box.height <= MAX_HEIGHT && box.width >= innerWidth - 2 &&
      Math.abs(box.bottom - innerHeight) <= 2;
    if (!fits || element.matches("dialog, [role=dialog], [role=alertdialog], [aria-modal=true]")) {
      return null;
    }
    if (NO_BAR.test(element.id) || NO_BAR.test(element.getAttribute("class") || "")) {
      return null;
    }
    if (element.querySelector("input, textarea, select, iframe, [contenteditable], [role=textbox]")) {
      return null;
    }
    return box.height;
  }

  function find() {
    // Enlarged, the page's foot is not that of the screen.
    if (document.fullscreenElement || visualViewport.scale > 1.01) {
      return null;
    }
    const hits = [0.1, 0.5, 0.9].map(share => document.elementFromPoint(innerWidth * share, innerHeight - 4));
    let element = hits[1];
    let color = null;
    while (element && element !== document.body && element !== document.documentElement) {
      // The color of what fills the bar, be it the bar itself or what it holds.
      if (!color && element.getBoundingClientRect().width >= innerWidth - 2) {
        color = background(element);
      }
      if (getComputedStyle(element).position === "fixed") {
        const height = measure(element);
        const isWhole = hits.every(hit => hit && element.contains(hit));
        return height && color && isWhole ? { element, height, color } : null;
      }
      element = element.parentElement;
    }
    return null;
  }

  /** The bar's own shadow again, and copies of the bar below it, one under the other. */
  function extend(found) {
    if (bar && (!found || found.element !== bar)) {
      if (bar.style.boxShadow === shadow) {
        bar.style.removeProperty("box-shadow");
      }
      bar = null;
    }
    if (!found || (found.element === bar && found.element.style.boxShadow === shadow)) {
      return;
    }
    const own = found.element === bar ? "none" : getComputedStyle(found.element).boxShadow;
    const copies = [];
    for (let y = Math.floor(found.height); y < BELOW; y += Math.floor(found.height)) {
      copies.push(`0 ${y}px 0 0 ${found.color}`);
    }
    bar = found.element;
    bar.style.setProperty("box-shadow", (own === "none" ? copies : [own, ...copies]).join(", "), "important");
    shadow = bar.style.boxShadow;
  }

  function tell(found) {
    const message = { height: found ? found.height : 0, width: innerWidth };
    const key = JSON.stringify(message);
    if (key !== last) {
      last = key;
      port.postMessage(message);
    }
  }

  function look() {
    timer = 0;
    if (document.hidden || !isOn) {
      return;
    }
    const found = find();
    const key = found ? `${found.height} ${found.color}` : "";
    if (key !== seen) {
      // Still on its way in or out, or only there for a moment.
      seen = key;
      later();
      return;
    }
    extend(found);
    tell(found);
  }

  function later() {
    if (isOn && !timer) {
      timer = setTimeout(look, SETTLED_MS);
    }
  }

  new MutationObserver(later).observe(document.documentElement, { attributes: true, childList: true, subtree: true });
  for (const type of ["scroll", "resize", "load", "transitionend", "animationend", "pageshow"]) {
    addEventListener(type, event => {
      if (type === "pageshow" && event.persisted) {
        last = "";
      }
      later();
    }, { capture: true, passive: true });
  }
  document.addEventListener("visibilitychange", later);
  port.onMessage.addListener(told => {
    isOn = told.on === true;
    last = "";
    if (isOn) {
      later();
    } else {
      extend(null);
    }
  });
})();
