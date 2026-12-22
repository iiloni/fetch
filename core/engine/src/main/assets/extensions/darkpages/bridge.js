"use strict";

// Runs before the engine, which replaces these on the object that browser.runtime and
// chrome.runtime share: keeps the real ones for content.js. Without them to call, the engine's
// own requests stay in this document, where content.js answers them (setFetchMethod).
//
// A page can be given the scripts twice, as the settings change while it starts. The first
// engine keeps it and goes on asking here, so what it put in place stays.
if (!globalThis.fetchBridge) {
  globalThis.fetchBridge = {
    send: browser.runtime.sendMessage.bind(browser.runtime),
    listen: browser.runtime.onMessage.addListener.bind(browser.runtime.onMessage),
  };
  chrome.runtime.sendMessage = undefined;
}
