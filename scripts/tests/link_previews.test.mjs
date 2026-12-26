// The link preview helper's scripts, run as they ship against stand-ins for a page and Gecko's `browser`.
// test_link_previews.py runs this with `node --test`.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";

const read = name =>
  readFileSync(new URL(`../../core/engine/src/main/assets/extensions/linkpreviews/${name}`, import.meta.url), "utf8");
const plain = value => JSON.parse(JSON.stringify(value));
const settled = () => new Promise(resolve => setImmediate(resolve));

const PAGE = "https://news.example.co.uk/today?page=2#top";
const BOX = { left: 20, top: 110, right: 220, bottom: 130, height: 20 };

/** A page at `address`, with links.js in it, in a session that previews `links`. In a frame, `around` has the page's origin and the frame's sandbox. */
async function open({ address = PAGE, links = "all", site = "example.co.uk", baseTarget = null, around = null } = {}) {
  class Element {
    constructor(tag, attributes = {}) {
      this.tag = tag;
      this.attributes = attributes;
      this.isContentEditable = attributes.contenteditable === "true";
    }
    matches(selector) {
      return selector.split(", ").includes(this.tag);
    }
    querySelectorAll(selector) {
      assert.equal(selector, "a[href]");
      return (this.attributes.links ?? []).map(attributes => new HTMLAnchorElement("a", attributes));
    }
    hasAttribute(name) {
      return name in this.attributes;
    }
    getClientRects() {
      return this.attributes.boxes ?? [BOX];
    }
    getBoundingClientRect() {
      if (this.attributes.box) {
        return this.attributes.box;
      }
      return this.attributes.boxes?.length === 0 ? { left: 0, top: 0, right: 0, bottom: 0 } : BOX;
    }
  }
  class Link extends Element {
    get href() {
      return this.attributes.href === undefined ? "" : new URL(this.attributes.href, address).href;
    }
    get target() {
      return this.attributes.target ?? "";
    }
    get relList() {
      return { contains: word => (this.attributes.rel ?? "").split(" ").includes(word) };
    }
  }
  class HTMLAnchorElement extends Link {}
  class HTMLAreaElement extends Link {}

  // As the DOM has it: those that capture first, then the others, in the order they were added.
  let listeners = [];
  const ports = [];
  const window = {
    origin: new URL(address).origin,
    innerWidth: 400,
    innerHeight: 800,
    visualViewport: { offsetLeft: 10, offsetTop: 100, width: 400 },
    addEventListener(type, call, { capture = false, once = false } = {}) {
      if (!listeners.some(it => it.type === type && it.call === call && it.capture === capture)) {
        listeners.push({ type, call, capture, once });
      }
    },
    removeEventListener(type, call, { capture = false } = {}) {
      listeners = listeners.filter(it => it.type !== type || it.call !== call || it.capture !== capture);
    },
  };
  window.top = window;
  // The page's own side of the window, where the engine's functions tell their names.
  const engines = (name, call) => Object.assign(call, { text: `function ${name}() {\n    [native code]\n}` });
  const opened = [];
  const native = engines("open", (...values) => {
    opened.push(values);
    return "a window";
  });
  const page = { open: native, Proxy: engines("Proxy", function (...values) { return new Proxy(...values); }) };
  window.wrappedJSObject = page;
  const tasks = [];
  if (around) {
    window.top = {
      get origin() {
        // As the DOM has it for a page of another site's.
        assert.equal(around.origin, window.origin, "Permission denied");
        return around.origin;
      },
    };
    window.top.top = window.top;
    window.parent = window.top;
    window.frameElement = new Element("iframe", around.sandbox === undefined ? {} : { sandbox: around.sandbox });
  }
  const browser = {
    runtime: {
      connectNative(app) {
        assert.equal(app, "org.iloni.fetch.linkpreviews");
        const port = {
          sent: [],
          onMessage: { addListener: call => (port.receive = call) },
          onDisconnect: { addListener: call => (port.drop = call) },
          postMessage: message => port.sent.push(plain(message)),
          disconnect: () => (port.isClosed = true),
        };
        ports.push(port);
        return port;
      },
      sendMessage: async ({ host }) => {
        assert.equal(host, new URL(address).hostname);
        return site;
      },
    },
  };
  const document = {
    baseURI: address,
    querySelector: () => (baseTarget === null ? null : new HTMLAnchorElement("base", { target: baseTarget })),
  };
  const context = { browser, document, location: new URL(address), window, Element, HTMLAnchorElement, HTMLAreaElement, URL };
  Object.assign(context, {
    XPCNativeWrapper: { unwrap: value => value },
    cloneInto: value => value,
    exportFunction: (call, scope, { defineAs }) => (scope[defineAs] = call),
    setTimeout: call => tasks.push(call),
    Event: { NONE: 0 },
  });
  vm.createContext(context);
  vm.runInContext("Function.prototype.toString = function () { return this.text ?? 'function () {}'; }", context);
  vm.runInContext(read("links.js"), context);
  await settled();
  const port = () => ports.at(-1);
  if (links) {
    port()?.receive({ links });
  }

  const fire = (type, event) => {
    for (const capture of [true, false]) {
      for (const listener of listeners.filter(it => it.type === type && it.capture === capture)) {
        if (listener.once) {
          listeners = listeners.filter(it => it !== listener);
        }
        listener.call(event);
      }
    }
  };
  return {
    ports,
    port,
    window,
    fire,
    /** What the page's scripts see of its window, and what its `open` was asked for. */
    page,
    opened,
    native,
    /** Taps `path`, from the innermost element out, and says whether the engine still follows it. */
    tap(path, event = {}, after = () => {}) {
      const nodes = path.map(([tag, attributes]) =>
        tag === "a"
          ? new HTMLAnchorElement(tag, attributes)
          : tag === "area"
            ? new HTMLAreaElement(tag, attributes)
            : new Element(tag, attributes),
      );
      const click = {
        isTrusted: true,
        eventPhase: 1,
        button: 0,
        clientX: 30,
        clientY: 120,
        defaultPrevented: false,
        preventDefault() {
          this.defaultPrevented = true;
        },
        composedPath: () => nodes,
        ...event,
      };
      const before = port().sent.length;
      fire("click", click);
      click.eventPhase = 0;
      after();
      tasks.splice(0).forEach(run => run());
      return { followed: !click.defaultPrevented, told: port().sent.slice(before) };
    },
  };
}

const link = (href, attributes = {}) => [["a", { href, ...attributes }]];
const assertLeftAlone = (result, what) => assert.deepEqual(result, { followed: true, told: [] }, what);

test("a tapped link is handed over in place of being followed", async () => {
  const page = await open();
  const { followed, told } = page.tap([["span"], ["a", { href: "/story" }], ["body"]]);
  assert.equal(followed, false);
  assert.deepEqual(told, [
    {
      url: "https://news.example.co.uk/story",
      newWindow: false,
      referrer: true,
      left: 10,
      top: 10,
      right: 210,
      bottom: 30,
      width: 400,
    },
  ]);
});

test("nothing is held back until the app says so, nor once it is gone", async () => {
  const page = await open({ links: null });
  assertLeftAlone(page.tap(link("https://other.example/")), "not told yet");
  page.port().receive({ links: "off" });
  assertLeftAlone(page.tap(link("https://other.example/")), "off");
  page.port().receive({ links: "all" });
  assert.equal(page.tap(link("https://other.example/")).followed, false);
  page.port().drop();
  const { followed } = page.tap(link("https://other.example/"));
  assert.equal(followed, true);
});

test("a page that deals with the tap itself keeps it", async () => {
  const page = await open();
  // Added last, as a page's own listeners are.
  page.window.addEventListener("click", event => event.preventDefault());
  assert.deepEqual(page.tap(link("https://other.example/")).told, []);
});

test("only an ordinary tap by the user counts", async () => {
  const page = await open();
  const other = link("https://other.example/");
  for (const event of [
    { isTrusted: false },
    { button: 1 },
    { ctrlKey: true },
    { metaKey: true },
    { shiftKey: true },
    { altKey: true },
  ]) {
    assertLeftAlone(page.tap(other, event), JSON.stringify(event));
  }
});

test("forms, controls and plain elements are none of its business", async () => {
  const page = await open();
  assertLeftAlone(page.tap([["button"], ["form"], ["body"]]), "a form's button");
  assertLeftAlone(page.tap([["input"], ["form"]]), "a form's field");
  assertLeftAlone(page.tap([["span"], ["button"], ["a", { href: "https://other.example/" }]]), "a button in a link");
  assertLeftAlone(page.tap([["div"], ["body"]]), "an element with a script");
});

test("links that lead nowhere new, or not to a page, are left alone", async () => {
  const page = await open();
  for (const [href, attributes] of [
    ["#section"],
    [PAGE],
    ["https://news.example.co.uk/today?page=2"],
    ["mailto:someone@example.com"],
    ["tel:123"],
    ["javascript:void 0"],
    ["blob:https://news.example.co.uk/1"],
    ["https://other.example/file.zip", { download: "" }],
    ["https://other.example/", { target: "reader" }],
    ["https://other.example/", { target: "_blank", rel: "opener" }],
    ["https://other.example/", { contenteditable: "true" }],
    [undefined],
  ]) {
    assertLeftAlone(page.tap(link(href, attributes)), `${href} ${JSON.stringify(attributes)}`);
  }
});

test("links within the site can be left alone", async () => {
  const page = await open({ links: "other" });
  for (const href of ["/story", "https://example.co.uk/", "https://shop.example.co.uk/"]) {
    assertLeftAlone(page.tap(link(href)), href);
  }
  for (const href of ["https://other.co.uk/", "https://notexample.co.uk/", "https://example.co.uk.evil.example/"]) {
    assert.equal(page.tap(link(href)).followed, false, href);
  }
});

test("without a name for its site a page goes by its host", async () => {
  const page = await open({ address: "https://www.example.com/", links: "other", site: null });
  assertLeftAlone(page.tap(link("https://shop.example.com/")), "a subdomain");
  assert.equal(page.tap(link("https://other.example/")).followed, false);
});

test("it says what the link asked for", async () => {
  const page = await open();
  const told = attributes => page.tap(link("https://other.example/", attributes)).told[0];
  assert.equal(told({ target: "_BLANK" }).newWindow, true);
  assert.equal(told({ target: "_top" }).newWindow, false);
  assert.equal(told({ rel: "nofollow noreferrer" }).referrer, false);
  assert.equal(told({ referrerpolicy: "origin" }).referrer, false);
  const based = await open({ baseTarget: "_blank" });
  assert.equal(based.tap(link("https://other.example/")).told[0].newWindow, true);
  assert.equal(based.tap(link("https://other.example/", { target: "_self" })).told[0].newWindow, false);
});

test("of a link over several lines it names the one under the finger", async () => {
  const page = await open();
  const boxes = [
    { left: 200, top: 100, right: 400, bottom: 118 },
    { left: 10, top: 119, right: 90, bottom: 137 },
  ];
  const { left, right } = page.tap(link("https://other.example/", { boxes })).told[0];
  assert.deepEqual([left, right], [0, 80]);
});

test("a link without a box of its own is where the finger was", async () => {
  const page = await open();
  const { left, top, right, bottom } = page.tap(link("https://other.example/", { boxes: [] })).told[0];
  assert.deepEqual([left, top, right, bottom], [20, 20, 20, 20]);
});

test("a link within the site that hides where it was is left to the engine", async () => {
  const page = await open();
  assertLeftAlone(page.tap(link("/story", { rel: "noreferrer" })), "noreferrer");
  assertLeftAlone(page.tap(link("https://shop.example.co.uk/", { referrerpolicy: "origin" })), "a policy");
});

test("a preview keeps the links for a new tab, and only those", async () => {
  const page = await open({ links: "tabs" });
  const other = "https://other.example/";
  const { followed, told } = page.tap(link(other, { target: "_blank" }));
  assert.equal(followed, false);
  assert.deepEqual([told[0].url, told[0].newWindow, told[0].referrer], [other, true, true]);
  for (const [href, attributes, what] of [
    [other, {}, "opens in its place anyway"],
    [other, { target: "_top" }, "likewise"],
    [other, { target: "sign-in" }, "a window with a name"],
    [other, { target: "_blank", rel: "opener" }, "one that can answer"],
    ["mailto:someone@example.com", { target: "_blank" }, "no page"],
    [`${other}file.zip`, { target: "_blank", download: "" }, "a download"],
  ]) {
    assertLeftAlone(page.tap(link(href, attributes)), what);
  }
  assertLeftAlone(page.tap([["button"], ["body"]]), "a script's window");
  const based = await open({ links: "tabs", baseTarget: "_blank" });
  assert.equal(based.tap(link(other)).followed, false);
});

test("a preview's page still deals with a tap itself", async () => {
  const page = await open({ links: "tabs" });
  page.window.addEventListener("click", event => event.preventDefault());
  assert.deepEqual(page.tap(link("https://other.example/", { target: "_blank" })).told, []);
});

/** Has the `page` open `values` itself at a tap, as selfh.st does, and says what it got back. */
function opensItself(page, ...values) {
  const got = [];
  page.window.addEventListener("click", event => {
    got.push(page.page.open(...values));
    event.preventDefault();
  });
  return got;
}
const OTHER = "https://other.example/";

test("a link the page opens itself, in a window it cannot hear from, is handed over", async () => {
  for (const links of ["all", "other", "tabs"]) {
    for (const [features, referrer] of [
      ["noopener", true],
      ["noopener,noreferrer", false],
      ["noreferrer=yes", false],
    ]) {
      const page = await open({ links });
      const got = opensItself(page, OTHER, "_blank", features);
      const { told } = page.tap(link(OTHER));
      assert.deepEqual([told[0].url, told[0].newWindow, told[0].referrer, told[0].left], [OTHER, true, referrer, 10]);
      assert.deepEqual([got, page.opened], [[null], []], "as noopener has it");
    }
  }
});

test("a window the page may stay in touch with is the engine's to open", async () => {
  for (const values of [
    [],
    [OTHER],
    [OTHER, "_blank"],
    [OTHER, "_blank", ""],
    [OTHER, "_blank", "noopener=0"],
    [OTHER, "_blank", "width=500,height=600"],
    [OTHER, "_blank", "noopener,width=500"],
    [OTHER, "sign-in", "noopener"],
    [OTHER, "_self", "noopener"],
    [{ toString: () => OTHER }, "_blank", "noopener"],
    ["https://accounts.example/", "_blank", "noopener"],
    ["http://[", "_blank", "noopener"],
  ]) {
    for (const links of ["all", "tabs"]) {
      const page = await open({ links });
      const got = opensItself(page, ...values);
      assert.deepEqual(page.tap(link(OTHER)).told, [], JSON.stringify(values));
      assert.deepEqual([got, page.opened], [["a window"], [values]]);
    }
  }
});

test("a tap on the card around a link is for that link", async () => {
  const card = ["div", { links: [{ href: "/tag" }, { href: OTHER }] }];
  const told = async (path, links = "all") => {
    const page = await open({ links });
    opensItself(page, OTHER, "_blank", "noopener");
    return page.tap(path).told.length;
  };
  assert.equal(await told([["p"], card, ["body"]]), 1);
  assert.equal(await told([["p"], card, ["body"]], "tabs"), 0, "in a preview, whose page would go");
  assert.equal(await told([["button"], card, ["body"]]), 0, "a button in it");
  assert.equal(await told([["[role=button]"], card, ["body"]]), 0, "one by another name");
  const root = { ...card[1], box: { ...BOX, bottom: BOX.top + 700, height: 700 } };
  assert.equal(await told([["p"], ["div", root], ["body"]]), 0, "most of the page");
  assert.equal(await told([["a", { href: "/tag" }], card, ["body"]]), 0, "another link in it");
  assert.equal(await told([["p"], ["form", card[1]], ["body"]]), 0, "a form");
  assert.equal(await told([["p"], ["main", card[1]], ["body"]]), 0, "the page is no card");
});

test("the setting goes for links the page opens too", async () => {
  for (const [links, href, count] of [
    ["off", OTHER, 0],
    ["other", "/story", 0],
    ["all", "/story", 1],
    ["all", "#section", 0],
  ]) {
    const page = await open({ links });
    opensItself(page, href, "_blank", "noopener");
    assert.equal(page.tap(link(href)).told.length, count, `${links} ${href}`);
    assert.equal(page.opened.length, 1 - count);
  }
});

test("a link the page opens and has followed as well is previewed once", async () => {
  const page = await open();
  page.window.addEventListener("click", () => page.page.open(OTHER, "_blank", "noopener"));
  const { followed, told } = page.tap(link(OTHER));
  assert.deepEqual([followed, told.length], [false, 1]);
  const quiet = await open();
  let isFollowed;
  quiet.window.addEventListener(
    "click",
    event => {
      quiet.page.open(OTHER, "_blank", "noopener");
      isFollowed = !event.defaultPrevented;
    },
    { capture: true },
  );
  assert.equal(quiet.tap(link(OTHER)).told.length, 1);
  assert.equal(isFollowed, false, "at once, as the page may keep the tap from the helper");
});

test("a page that opens the link once the tap is over has a tab", async () => {
  const page = await open();
  const late = () => page.page.open(OTHER, "_blank", "noopener");
  assert.equal(page.tap(link(OTHER), {}, late).told.length, 1, "the link itself, once");
  assert.equal(page.opened.length, 1);
});

test("an app that has just gone leaves the window to the engine", async () => {
  const page = await open();
  page.port().postMessage = () => {
    throw new Error("disconnected");
  };
  const got = opensItself(page, OTHER, "_blank", "noopener");
  page.tap(link(OTHER));
  assert.deepEqual(got, ["a window"]);
});

test("a card's link that is out of sight has the preview come from the finger", async () => {
  const page = await open();
  opensItself(page, OTHER, "_blank", "noopener");
  const away = { left: 0, top: 5000, right: 100, bottom: 5020 };
  const card = ["div", { links: [{ href: OTHER, box: away, boxes: [away] }] }];
  const { left, top, right, bottom } = page.tap([["p"], card, ["body"]]).told[0];
  assert.deepEqual([left, top, right, bottom], [20, 20, 20, 20]);
});

test("a tap is good for one preview", async () => {
  const page = await open();
  page.window.addEventListener("click", () => page.page.open("https://ad.example/"));
  opensItself(page, OTHER, "_blank", "noopener");
  assert.deepEqual(page.tap(link(OTHER)).told, []);
  assert.equal(page.opened.length, 2);
});

test("the page's window is its own again after the tap", async () => {
  const page = await open();
  let kept;
  page.window.addEventListener("click", event => {
    kept = page.page.open;
    event.preventDefault();
  });
  page.tap(link(OTHER));
  assert.notEqual(kept, page.native);
  assert.equal(page.page.open, page.native);
  assert.equal(kept(OTHER, "_blank", "noopener"), "a window", "one it has kept works on");
  page.tap([["button"], ["div", { links: [{ href: OTHER }] }]]);
  assert.equal(kept, page.native, "a button's tap is not watched at all");
});

test("a window.open that is not the engine's is left alone", async () => {
  for (const change of [
    page => (page.open = () => "the page's"),
    page => (page.Proxy = function () {}),
    page => Object.freeze(page),
  ]) {
    const page = await open();
    change(page.page);
    const { open: before } = page.page;
    opensItself(page, OTHER, "_blank", "noopener");
    assert.deepEqual(page.tap(link(OTHER)).told, []);
    assert.equal(page.page.open, before);
  }
});

test("a preview's links within the site or the page stay in it too", async () => {
  const page = await open({ links: "tabs" });
  const referrer = (href, attributes) => page.tap(link(href, { target: "_blank", ...attributes })).told[0].referrer;
  assert.equal(referrer("#section"), true);
  assert.equal(referrer("/story", { rel: "noreferrer" }), true, "without it, the site's own cookies would be left out");
  assert.equal(referrer("https://other.example/", { rel: "noreferrer" }), false);
});

test("the page's own frames take part in a preview alone", async () => {
  const { origin } = new URL(PAGE);
  const wide = { target: "_blank" };
  for (const links of ["all", "other"]) {
    const frame = await open({ links, around: { origin } });
    assertLeftAlone(frame.tap(link("https://other.example/", wide)), links);
  }
  const frame = await open({ links: "tabs", around: { origin } });
  assert.equal(frame.tap(link("https://other.example/", wide)).told[0].referrer, true);
  const quiet = { ...wide, rel: "noreferrer" };
  assert.equal(frame.tap(link("https://example.co.uk/", quiet)).told[0].referrer, true, "it knows its site too");
});

test("a frame that may not be allowed to open anything is left to the engine", async () => {
  const { origin } = new URL(PAGE);
  for (const around of [
    { origin: "https://around.example" },
    { origin, sandbox: "allow-scripts allow-same-origin" },
  ]) {
    const frame = await open({ links: "tabs", around });
    assert.equal(frame.ports.length, 0, JSON.stringify(around));
  }
});

test("a page kept for going back connects anew", async () => {
  const page = await open();
  const first = page.port();
  page.fire("pageshow", { persisted: false });
  assert.equal(page.ports.length, 1);
  page.fire("pageshow", { persisted: true });
  assert.equal(page.ports.length, 2);
  assert.ok(first.isClosed);
  assertLeftAlone(page.tap(link("https://other.example/")), "until it is told");
  first.receive({ links: "all" });
  assertLeftAlone(page.tap(link("https://other.example/")), "by the port it has");
});

test("the background script names a host's site and survives one it cannot", async () => {
  let ask;
  const getDomain = (host, options) => {
    if (!host) {
      throw new Error("Invalid hostname");
    }
    assert.ok(options.allowIPAddress && options.allowPlainSuffix && options.allowUnknownSuffix);
    return host.split(".").slice(-2).join(".");
  };
  const browser = { publicSuffix: { getDomain }, runtime: { onMessage: { addListener: call => (ask = call) } } };
  vm.runInContext(read("background.js"), vm.createContext({ browser, Promise }));
  assert.equal(await ask({ host: "news.example.com" }), "example.com");
  assert.equal(await ask({ host: "" }), null);
});
