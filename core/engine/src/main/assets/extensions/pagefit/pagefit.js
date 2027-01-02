"use strict";

// Tells the app, as a field gets the focus, whether the page fits the screen and doesn't scroll itself, as a chat with a list
// inside it. The app makes room for the keyboard in another way then (PageFitHelper.kt). It only reads.
//
// Bump the manifest's version with any change here, or installed copies keep the old script.
(() => {
  const APP = "org.iloni.fetch.pagefit";

  function fits() {
    const root = document.documentElement;
    if (root.scrollHeight - root.clientHeight <= 1) {
      return true;
    }
    // What the page is held to: its body's word counts where the root has none of its own.
    const own = getComputedStyle(root).overflowY;
    const held = own === "visible" && document.body ? getComputedStyle(document.body).overflowY : own;
    return held === "hidden" || held === "clip";
  }

  function tell() {
    browser.runtime.sendNativeMessage(APP, { fits: fits() }).catch(() => {});
  }

  addEventListener("focusin", tell, { capture: true, passive: true });
  // A field in a frame: only the page losing the focus to it shows here.
  addEventListener("blur", event => {
    if (event.target === window) {
      tell();
    }
  }, { capture: true, passive: true });
})();
