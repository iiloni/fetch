"use strict";

// Darkens light pages as the app asks (DarkPagesMessages.kt), with Dark Reader's engine. The app
// sends which pages to darken: a choice for every site and the sites that differ, one set for
// regular tabs and one for private ones. Both stay in this page's memory. Nothing is stored,
// and nothing about a page is sent to the app.
//
// Content scripts are registered only while some page is to be darkened, so the engine costs
// other pages nothing. Their settings come as code in front of them, which makes them known as a
// document starts, before it can paint in its light colors.
//
// Bump the manifest's version with any change in this directory, or installed copies stay.
const APP = "org.iloni.fetch.darkpages";
const PAGES = ["http://*/*", "https://*/*"];
const ENGINE = ["bridge.js", "darkreader/darkreader.js", "detector.js", "content.js"];
const OFF = { enabled: false, sites: {} };

let settings = { regular: OFF, private: OFF };
let registered = [];
let applied = Promise.resolve();

const read = path => fetch(browser.runtime.getURL(path)).then(response => response.text());

// Read once a page is first darkened.
let sites = null;
function loadSites() {
  sites ??= Promise.all(
    ["dynamic-theme-fixes", "detector-hints", "dark-sites"].map(name => read(`darkreader/${name}.config`)),
  ).then(([fixes, hints, dark]) => DarkSites.create({ fixes, hints, dark }));
  return sites;
}

const isActive = ({ enabled, sites: choices }) => enabled || Object.values(choices).includes(true);

const settingsFor = tab => (tab.incognito ? settings.private : settings.regular);

// Runs in front of the engine. A page's own scripts cannot see it.
const preamble = (choice, common) =>
  `globalThis.fetchDarkPages = ${JSON.stringify({ settings: choice, common })};`;

async function apply(next) {
  settings = { regular: next.regular || OFF, private: next.private || OFF };
  const stale = registered;
  registered = [];
  const stores = [
    ["firefox-default", settings.regular],
    ["firefox-private", settings.private],
  ].filter(([, choice]) => isActive(choice));
  const common = stores.length ? (await loadSites()).common : null;
  for (const [cookieStoreId, choice] of stores) {
    registered.push(
      await browser.contentScripts.register({
        matches: PAGES,
        js: [{ code: preamble(choice, common) }, ...ENGINE.map(file => ({ file }))],
        cookieStoreId,
        allFrames: true,
        matchAboutBlank: true,
        runAt: "document_start",
      }),
    );
  }
  // After the new ones, so a page starting meanwhile is never missed; one that gets both keeps
  // the first engine and the last settings.
  await Promise.all(stale.map(script => script.unregister()));
  await Promise.all((await browser.tabs.query({})).map(update));
}

// Open pages follow at once. Those opened before there was anything to darken have no engine yet.
// Only the page itself is asked, as a frame may have the engine without it; it tells its frames.
async function update(tab) {
  const choice = settingsFor(tab);
  try {
    await browser.tabs.sendMessage(tab.id, { type: "settings", settings: choice }, { frameId: 0 });
  } catch {
    if (!isActive(choice)) {
      return;
    }
    const where = { allFrames: true, matchAboutBlank: true, runAt: "document_start" };
    try {
      const { common } = await loadSites();
      await browser.tabs.executeScript(tab.id, { ...where, code: preamble(choice, common) });
      for (const file of ENGINE) {
        await browser.tabs.executeScript(tab.id, { ...where, file });
      }
    } catch {
      // Not a web page, or gone meanwhile.
    }
  }
}

// Going back can show a page kept from before there was anything to darken, which no
// registration reaches.
browser.tabs.onUpdated.addListener((id, { status }, tab) => {
  if (status === "complete" && isActive(settingsFor(tab))) {
    update(tab);
  }
});

browser.runtime.onMessage.addListener((message, sender) => {
  switch (message?.type) {
    // A page about to be darkened.
    case "about":
      return loadSites().then(known => known.about(message.url));
    // A page back from the back-forward cache, which missed what changed meanwhile.
    case "settings":
      return Promise.resolve(settingsFor(sender.tab));
    // A frame asks whether the page around it is darkened.
    case "frame":
      return browser.tabs.sendMessage(sender.tab.id, { type: "isDarkened" }, { frameId: 0 });
    // The page settled whether it is, for its frames.
    case "page":
      browser.tabs.sendMessage(sender.tab.id, { type: "frame", darken: message.darken }).catch(() => {});
      return undefined;
    default:
      return undefined;
  }
});

const port = browser.runtime.connectNative(APP);
port.onMessage.addListener(next => {
  applied = applied.then(() => apply(next)).catch(error => console.error("Fetch dark pages:", error));
});
