// The dark pages helper's scripts, run as they ship against a stand-in for Gecko's `browser`.
// test_dark_pages.py runs this with `node --test`.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";

const ROOT = new URL("../../core/engine/src/main/assets/extensions/darkpages/", import.meta.url);
const read = path => readFileSync(new URL(path, ROOT), "utf8");
const lists = {
  fixes: read("darkreader/dynamic-theme-fixes.config"),
  hints: read("darkreader/detector-hints.config"),
  dark: read("darkreader/dark-sites.config"),
};
// Objects made in another realm have other prototypes: compare what they hold.
const plain = value => JSON.parse(JSON.stringify(value));
const settled = () => new Promise(resolve => setTimeout(resolve, 20));

function sitesOf(given) {
  // As Gecko does, but knowing only one way to get a selector wrong.
  const querySelector = selector => {
    if (selector.includes("{")) throw new SyntaxError(selector);
  };
  const document = { createDocumentFragment: () => ({ querySelector }) };
  const context = vm.createContext({ URL, document });
  vm.runInContext(`${read("sites.js")}; globalThis.create = DarkSites.create;`, context);
  return context.create(given);
}

const small = sitesOf({
  fixes: "*\n\nINVERT\n.common\n\nCSS\n.a { color: red }\n\n====\n\nexample.com\n\nCSS\n.b { color: blue }\n\nIGNORE INLINE STYLE\n.c\n\n====\n\nexample.com/docs/*\n\nINVERT\n.docs\n",
  hints: "hinted.example\n\nTARGET\nhtml\n\nMATCH\n.dark\n.night\n\n====\n\nlight.example\n\nNO DARK THEME\n\n====\n\nsystem.example\n\nSYSTEM THEME\n",
  dark: "dark.example\n*.wide.example\nhost.example/dark/\n/^https:\\/\\/re[0-9]\\.example/\n^exact.example$\nported.example:8080",
});

test("a site's fix is added to the common one, and the longest name wins", () => {
  assert.equal(small.about("https://plain.example/").fix, null);
  const site = plain(small.about("https://www.example.com/page").fix);
  assert.deepEqual(site.invert, [".common"]);
  assert.equal(site.css, ".a { color: red }\n.b { color: blue }");
  assert.deepEqual(site.ignoreInlineStyle, [".c"]);
  assert.deepEqual(plain(small.about("https://example.com/docs/x").fix.invert), [".common", ".docs"]);
});

test("addresses match as in Dark Reader", () => {
  const isDark = url => small.about(url).isDark;
  for (const url of [
    "https://dark.example/any",
    "https://www.dark.example/",
    "https://a.wide.example/",
    "https://host.example/dark/x",
    "https://re1.example/",
    "https://exact.example/",
    "http://ported.example:8080/",
  ]) {
    assert.equal(isDark(url), true, url);
  }
  for (const url of [
    "https://sub.dark.example/",
    "https://notdark.example/",
    "https://host.example/light/",
    "https://www.exact.example/",
    "https://exact.example/page",
    "https://ported.example/",
    "http://[::1]/",
    "http://localhost:3000/",
  ]) {
    assert.equal(isDark(url), false, url);
  }
});

test("hints say how a site's own dark theme shows", () => {
  assert.deepEqual(plain(small.about("https://hinted.example/").hint), {
    noDarkTheme: false,
    systemTheme: false,
    target: "html",
    match: [".dark", ".night"],
  });
  assert.equal(small.about("https://light.example/").hint.noDarkTheme, true);
  assert.equal(small.about("https://system.example/").hint.systemTheme, true);
  assert.equal(small.about("https://plain.example/").hint, null);
});

test("a selector that cannot be read is left out, as the engine would stop at it", () => {
  const sites = sitesOf({
    fixes: "typo.example\n\nIGNORE INLINE STYLE\nsvg {\n.a\n\nIGNORE IMAGE ANALYSIS\n.b\nimg {\n",
    hints: "",
    dark: "",
  });
  const { fix } = plain(sites.about("https://typo.example/"));
  assert.deepEqual(fix.ignoreInlineStyle, [".a"]);
  assert.deepEqual(fix.ignoreImageAnalysis, [".b"]);
});

test("the shipped lists are read whole", () => {
  const sites = sitesOf(lists);
  assert.ok(sites.common.invert.includes(".jfk-bubble.gtx-bubble"));
  assert.ok(sites.common.css.includes("--darkreader-neutral-background"));
  const wikipedia = sites.about("https://en.wikipedia.org/wiki/Moon");
  assert.equal(wikipedia.hint.match[0], ".skin-theme-clientpref-night");
  assert.equal(sites.about("https://arxiv.org/abs/1").hint.noDarkTheme, true);
  assert.equal(sites.about("https://www.newgrounds.com/").isDark, true);
});

// The background page with everything it does to Gecko written down.
function background({ tabs = [], unreachable = [] } = {}) {
  const calls = { registered: [], unregistered: 0, sent: [], executed: [] };
  let onMessage;
  let onSettings;
  let onUpdated;
  const browser = {
    runtime: {
      getURL: path => path,
      connectNative: app => {
        calls.app = app;
        return { onMessage: { addListener: listener => (onSettings = listener) } };
      },
      onMessage: { addListener: listener => (onMessage = listener) },
    },
    contentScripts: {
      register: async options => {
        calls.registered.push(plain(options));
        return { unregister: async () => calls.unregistered++ };
      },
    },
    tabs: {
      onUpdated: { addListener: listener => (onUpdated = listener) },
      query: async () => tabs,
      sendMessage: async (id, message, options) => {
        if (unreachable.includes(id)) {
          throw new Error("Receiving end does not exist");
        }
        calls.sent.push(plain({ id, message, options: options ?? null }));
        return true;
      },
      executeScript: async (id, details) => calls.executed.push({ id, ...details }),
    },
  };
  const context = vm.createContext({ URL, console, browser, fetch: async path => ({ text: async () => read(path) }) });
  vm.runInContext(read("sites.js"), context);
  vm.runInContext(read("background.js"), context);
  return {
    calls,
    apply: async message => {
      onSettings(message);
      await settled();
    },
    ask: (message, tab) => onMessage(message, { tab }),
    show: async (tab, status = "complete") => {
      onUpdated(tab.id, { status }, tab);
      await settled();
    },
  };
}

const set = (enabled, sites = {}) => ({ enabled, sites });

test("nothing is registered while no page is to be darkened", async () => {
  const page = background({ tabs: [{ id: 1, incognito: false }], unreachable: [1] });
  assert.equal(page.calls.app, "org.iloni.fetch.darkpages");
  await page.apply({ regular: set(false, { "https://a.example": false }), private: set(false) });
  assert.equal(page.calls.registered.length, 0);
  assert.equal(page.calls.executed.length, 0);
});

test("a private tab's sites are given to private tabs alone", async () => {
  const page = background({
    tabs: [
      { id: 1, incognito: false },
      { id: 2, incognito: true },
    ],
  });
  await page.apply({ regular: set(true), private: set(true, { "https://secret.example": false }) });
  const [regular, secret] = page.calls.registered;
  assert.equal(regular.cookieStoreId, "firefox-default");
  assert.equal(secret.cookieStoreId, "firefox-private");
  assert.ok(!JSON.stringify(regular).includes("secret.example"));
  assert.ok(secret.js[0].code.includes("secret.example"));
  assert.ok(!JSON.stringify(page.calls.sent.filter(sent => sent.id === 1)).includes("secret.example"));
  assert.ok(JSON.stringify(page.calls.sent.filter(sent => sent.id === 2)).includes("secret.example"));
});

test("only private tabs are touched when only a private site is darkened", async () => {
  const page = background();
  await page.apply({ regular: set(false), private: set(false, { "https://secret.example": true }) });
  assert.deepEqual(page.calls.registered.map(script => script.cookieStoreId), ["firefox-private"]);
});

test("settings come before the engine, as the document starts and in every frame", async () => {
  const page = background();
  await page.apply({ regular: set(true), private: set(false) });
  const [script] = page.calls.registered;
  assert.match(script.js[0].code, /^globalThis\.fetchDarkPages = /);
  assert.deepEqual(
    script.js.slice(1).map(js => js.file),
    ["bridge.js", "darkreader/darkreader.js", "detector.js", "content.js"],
  );
  assert.equal(script.runAt, "document_start");
  assert.ok(script.allFrames && script.matchAboutBlank);
});

test("open pages follow: told if they can hear, given the engine if not", async () => {
  const page = background({ tabs: [{ id: 1 }, { id: 2 }], unreachable: [2] });
  await page.apply({ regular: set(true), private: set(false) });
  assert.deepEqual(page.calls.sent, [{ id: 1, message: { type: "settings", settings: set(true) }, options: { frameId: 0 } }]);
  assert.ok(page.calls.executed.length > 1 && page.calls.executed.every(script => script.id === 2));

  await page.apply({ regular: set(false), private: set(false) });
  assert.equal(page.calls.unregistered, 1);
  assert.deepEqual(plain(page.calls.sent.at(-1).message.settings), set(false));
});

test("a page shown again from before there was anything to darken is given the engine", async () => {
  const page = background({ unreachable: [3] });
  await page.show({ id: 3 });
  assert.equal(page.calls.executed.length, 0, "nothing while off");
  await page.apply({ regular: set(true), private: set(false) });
  await page.show({ id: 3 }, "loading");
  await page.show({ id: 3, incognito: true });
  assert.equal(page.calls.executed.length, 0);
  await page.show({ id: 3 });
  assert.deepEqual(page.calls.executed.map(script => script.file), [undefined, "bridge.js", "darkreader/darkreader.js", "detector.js", "content.js"]);
  await page.show({ id: 4 });
  assert.equal(page.calls.executed.length, 5, "one that has it is only told");
});

test("frames hear from the page around them", async () => {
  const page = background();
  assert.equal(await page.ask({ type: "frame" }, { id: 7 }), true);
  assert.deepEqual(page.calls.sent.at(-1), { id: 7, message: { type: "isDarkened" }, options: { frameId: 0 } });
  page.ask({ type: "page", darken: false }, { id: 7 });
  assert.deepEqual(page.calls.sent.at(-1).message, { type: "frame", darken: false });
});

// A document with an engine that only writes down what it is asked.
function page({ url = "https://example.com/a", settings = set(true), about = {}, framed, looksDark = false, leadsTo } = {}) {
  const calls = { engine: [], sent: [] };
  let listener;
  let fetcher;
  const isFrame = framed !== undefined;
  const runtime = {
    sendMessage: async message => {
      calls.sent.push(plain(message));
      if (message.type === "about") return { fix: null, hint: null, isDark: false, ...about };
      if (message.type === "frame") return framed;
      return undefined;
    },
    onMessage: { addListener: added => (listener = added) },
  };
  const window = { addEventListener() {} };
  window.top = isFrame ? {} : window;
  const context = vm.createContext({
    URL,
    window,
    location: new URL(url),
    browser: { runtime },
    chrome: { runtime },
    matchMedia: () => ({ matches: true }),
    fetch: async address => ({ url: leadsTo ?? address, headers: new Headers({ "content-type": "text/css" }) }),
    fetchDarkTheme: { detect: callback => callback(looksDark), follow() {}, stop() {} },
  });
  vm.runInContext(`globalThis.fetchDarkPages = ${JSON.stringify({ settings, common: { css: "common" } })}`, context);
  vm.runInContext(read("bridge.js"), context);
  // As the published engine does when it loads.
  context.chrome.runtime.sendMessage = () => "first";
  context.DarkReader = {
    enable: (theme, fix) => calls.engine.push(fix.css),
    disable: () => calls.engine.push("off"),
    setFetchMethod: method => (fetcher = method),
  };
  vm.runInContext(read("content.js"), context);
  return {
    calls,
    context,
    tell: message => listener(message),
    load: address => fetcher(address),
    loadAsEngine: address => vm.runInContext("address => fetch(address)", context)(address),
  };
}

test("given the scripts twice, a page keeps the first engine and its requests", async () => {
  const twice = page();
  await settled();
  const { context, calls } = twice;
  vm.runInContext(`globalThis.fetchDarkPages = ${JSON.stringify({ settings: set(false), common: null })}`, context);
  vm.runInContext(read("bridge.js"), context);
  // The second engine wraps what it finds: until content.js runs, the first is still asked.
  const first = context.chrome.runtime.sendMessage;
  assert.equal(first(), "first");
  context.chrome.runtime.sendMessage = () => "second";
  context.DarkReader = {};
  vm.runInContext(read("content.js"), context);
  assert.equal(context.chrome.runtime.sendMessage, first);
  assert.deepEqual(calls.engine, ["common", "off"], "and follows the newer settings");
});

test("a light page is darkened at once, and once", async () => {
  const light = page();
  assert.deepEqual(light.calls.engine, ["common"], "before anything answers");
  await settled();
  assert.deepEqual(light.calls.engine, ["common"]);
  assert.deepEqual(light.calls.sent.at(-1), { type: "page", darken: true });
});

test("a page dark by itself, by a list or by its looks, keeps its colors", async () => {
  for (const given of [{ about: { isDark: true } }, { looksDark: true }, { about: { hint: { systemTheme: true, match: [] } } }]) {
    const dark = page(given);
    await settled();
    assert.equal(dark.calls.engine.at(-1), "off");
    assert.equal(dark.calls.sent.at(-1).darken, false);
  }
});

test("a site's fix replaces the common one", async () => {
  const fixed = page({ about: { fix: { css: "site" } } });
  await settled();
  assert.deepEqual(fixed.calls.engine, ["common", "site"]);
});

test("the site's own choice wins, live, and another site's changes nothing", async () => {
  const left = page({ settings: set(true, { "https://example.com": false }) });
  await settled();
  assert.deepEqual(left.calls.engine, []);
  left.tell({ type: "settings", settings: set(true) });
  await settled();
  assert.deepEqual(left.calls.engine, ["common"]);
  left.tell({ type: "settings", settings: set(true, { "https://other.example": false }) });
  await settled();
  assert.deepEqual(left.calls.engine, ["common"]);
  left.tell({ type: "settings", settings: set(false) });
  assert.deepEqual(left.calls.engine, ["common", "off"]);
});

test("a frame does as the page around it", async () => {
  const dark = page({ framed: true, settings: set(false, { "https://around.example": true }) });
  await settled();
  assert.deepEqual(dark.calls.engine, ["common"]);
  const light = page({ framed: false });
  await settled();
  assert.deepEqual(light.calls.engine, ["common", "off"]);
});

test("nothing on the device or its network is read for a page from elsewhere", async () => {
  const web = page({ url: "https://example.com/" });
  await web.load("https://cdn.example/a.css");
  for (const address of [
    "https://localhost/a.css",
    "https://router/a.css",
    "https://nas.local/a.css",
    "https://192.168.1.1/a.css",
    "https://0x7f000001/a.css",
    "https://172.16.0.1/a.css",
    "https://[::1]/a.css",
    "https://[fe80::1]/a.css",
    "http://cdn.example/a.css",
    "file:///etc/hosts",
  ]) {
    await assert.rejects(web.load(address), address);
  }
  await page({ url: "http://192.168.1.1/" }).load("http://192.168.1.1/a.css");
  // An address of the page's own site, which the engine reads by itself, that leads there.
  await web.loadAsEngine("https://example.com/a.css");
  for (const leadsTo of ["https://nas/a.css", "https://box.home.arpa/a.css"]) {
    const led = page({ url: "https://example.com/", leadsTo });
    await assert.rejects(led.loadAsEngine("https://example.com/a.css"), leadsTo);
    await assert.rejects(led.load("https://cdn.example/a.css"), leadsTo);
  }
});

// Whether detector.js finds a page of one element dark, given what Gecko computes for its colors.
function looksDark({ root = {}, body = {}, element = {} } = {}) {
  const NOTHING = { filter: "none", colorScheme: "normal", backgroundColor: "rgba(0, 0, 0, 0)", color: "rgb(0, 0, 0)" };
  const node = (localName, style) => ({
    localName,
    style: { ...NOTHING, ...style },
    classList: { contains: () => false },
    dataset: {},
  });
  const document = {
    readyState: "complete",
    styleSheets: [],
    querySelector: () => null,
    documentElement: node("html", root),
    body: node("body", body),
  };
  const shown = node("main", element);
  document.elementFromPoint = () => shown;
  const context = vm.createContext({
    document,
    innerWidth: 400,
    innerHeight: 800,
    getComputedStyle: of => of.style,
  });
  vm.runInContext(read("detector.js"), context);
  let answer;
  context.fetchDarkTheme.detect(isDark => (answer = isDark));
  return answer;
}

// #0f5132 and #f4f1ea, in each format as GeckoView's getComputedStyle writes it.
const FORMATS = {
  "rgb()": ["rgb(15, 81, 50)", "rgb(244, 241, 234)"],
  "oklch()": ["oklch(0.3864 0.0832 157.54)", "oklch(0.9585 0.0098 87.47)"],
  "oklab()": ["oklab(0.3864 -0.0769 0.0318)", "oklab(0.9585 0.0004 0.0098)"],
  "lch()": ["lch(29.9075 29.8701 155.71)", "lch(95.2345 3.7657 87.89)"],
  "lab()": ["lab(29.9075 -27.2259 12.287)", "lab(95.2345 0.1385 3.7632)"],
  "color(srgb)": ["color(srgb 0.0588 0.3176 0.1961)", "color(srgb 0.9569 0.9451 0.9176)"],
  "color(srgb-linear)": ["color(srgb-linear 0.0048 0.0823 0.0319)", "color(srgb-linear 0.9047 0.8796 0.8228)"],
  "color(display-p3)": ["color(display-p3 0.1453 0.3127 0.2062)", "color(display-p3 0.9548 0.9455 0.9204)"],
  "color(xyz-d65)": ["color(xyz-d65 0.0372 0.0622 0.0402)", "color(xyz-d65 0.8361 0.8808 0.9044)"],
  "color(xyz-d50)": ["color(xyz-d50 0.0383 0.062 0.0308)", "color(xyz-d50 0.851 0.8817 0.6855)"],
};
const withAlpha = (color, alpha) =>
  color.startsWith("rgb(") ? color.replace("rgb(", "rgba(").replace(")", `, ${alpha})`) : color.replace(")", ` / ${alpha})`);

for (const [format, [dark, light]] of Object.entries(FORMATS)) {
  test(`dark and light are told apart in ${format}`, () => {
    const page = (background, color) => looksDark({ root: { color }, body: { backgroundColor: background, color }, element: { color } });
    assert.equal(page(dark, light), true, "light on dark");
    assert.equal(page(light, dark), false, "dark on light");
    assert.equal(looksDark({ root: { color: light }, element: { color: light } }), true, "light text alone");
    assert.equal(looksDark({ root: { color: dark }, element: { color: dark } }), false, "dark text alone");

    const box = backgroundColor =>
      looksDark({ root: { color: light }, body: { backgroundColor: dark }, element: { backgroundColor, color: light } });
    assert.equal(box(dark), true, "a dark box");
    assert.equal(box(light), false, "a light box");
    assert.equal(box(withAlpha(light, 0.1)), true, "a see-through box counts by its text");
    // Over white, three quarters of it is dark and a quarter is not.
    assert.equal(page(withAlpha(dark, 0.75), light), true, "mostly dark");
    assert.equal(page(withAlpha(dark, 0.25), light), false, "mostly white behind it");
  });
}

test("dark text on nothing counts only where the page's background is not dark", () => {
  const [dark, light] = FORMATS["rgb()"];
  const over = (background, element) =>
    looksDark({ root: { color: light }, body: { backgroundColor: background }, element: { color: dark, ...element } });
  assert.equal(over(dark), true, "on a dark page");
  assert.equal(over(light), false, "on a light page");
  assert.equal(over("rgba(0, 0, 0, 0)"), true, "on a page dark by its own text");
  assert.equal(looksDark({ element: { color: dark } }), false, "on a page that says nothing");
  assert.equal(over(dark, { backgroundColor: light }), false, "a light box still counts");
});

test("a color's missing parts count as nothing, and tiny ones are read", () => {
  const page = backgroundColor => looksDark({ body: { backgroundColor }, element: { color: "rgb(255, 255, 255)" } });
  for (const dark of ["oklch(none none none)", "lab(20 none none)", "color(srgb none 0.2 none)", "oklab(0.2 1e-7 -1e-7)"]) {
    assert.equal(page(dark), true, dark);
  }
  for (const light of ["oklch(1 none none)", "oklch(0.2 0 0 / none)", "color(display-p3 none 1 none)"]) {
    assert.equal(page(light), false, light);
  }
});

test("a color that cannot be read leaves the page darkened", () => {
  const text = { color: "rgb(255, 255, 255)" };
  for (const color of ["color(rec2020 0 0 0)", "oklch(0.2 0.1)", "oklch(0.2 0.1 infinity)", "constructor(0 0 0)", "rgb(0, 0, zero)", ""]) {
    assert.equal(looksDark({ body: { backgroundColor: color }, element: text }), false, color);
    assert.equal(looksDark({ body: { backgroundColor: "rgb(0, 0, 0)" }, element: { ...text, backgroundColor: color } }), false, color);
  }
});

test("Dark Reader's own darkened white is not taken for a dark theme", () => {
  const over = backgroundColor =>
    looksDark({ body: { backgroundColor: "rgb(0, 0, 0)" }, element: { backgroundColor, color: "rgb(255, 255, 255)" } });
  assert.equal(over("rgb(24, 26, 27)"), false);
  assert.equal(over("rgb(24, 26, 28)"), true);
});
