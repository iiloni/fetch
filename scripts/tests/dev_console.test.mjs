// The dev console helper's scripts, run as they ship against stand-ins for a page and Gecko's `browser`.
// test_dev_console.py runs this with `node --test`.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { types } from "node:util";
import vm from "node:vm";

const read = name =>
  readFileSync(new URL(`../../core/engine/src/main/assets/extensions/devconsole/${name}`, import.meta.url), "utf8");
const plain = value => JSON.parse(JSON.stringify(value));
const settled = async () => {
  for (let turn = 0; turn < 20; turn++) {
    await new Promise(resolve => setImmediate(resolve));
  }
};
const pause = ms => new Promise(resolve => setTimeout(resolve, ms));

/** Gecko's `event` objects. */
function eventOf() {
  const listeners = new Set();
  return {
    listeners,
    addListener: (call, ...more) => listeners.add(Object.assign(call, { more })),
    removeListener: call => listeners.delete(call),
    fire: (...details) => Array.from(listeners, call => call(...details)),
  };
}

/** Two ends of a port, the page's and the background's. */
function portPair(name, sender) {
  const end = () => ({ name, sent: [], onMessage: eventOf(), onDisconnect: eventOf(), isClosed: false });
  const [here, there] = [end(), end()];
  for (const [port, other] of [
    [here, there],
    [there, here],
  ]) {
    port.postMessage = message => {
      port.sent.push(plain(message));
      other.onMessage.fire(structuredClone(plain(message)));
    };
    port.disconnect = () => {
      if (!port.isClosed) {
        port.isClosed = other.isClosed = true;
        other.onDisconnect.fire(other);
      }
    };
  }
  there.sender = sender;
  return [here, there];
}

// describe.js

/**
 * Gecko's views of a page's values: here one and the same, but for Proxies. Those look empty, and only what a method of
 * another class says of them tells them apart, as DevConsoleTest has the engine show.
 */
const XPCNativeWrapper = Object.assign(
  value => (!types.isProxy(value) ? value : typeof value === "function" ? function () {} : Array.isArray(value) ? [] : {}),
  { unwrap: value => value },
);
/** Has the script see `pageMap.prototype.get` as the engine's own. */
const seeNative = context => {
  context.nativeGet = pageMap.prototype.get;
  vm.runInContext(
    `{ const { toString } = Function.prototype;
       Function.prototype.toString = function () {
         return this === nativeGet ? "function get() {\\n    [native code]\\n}" : toString.call(this);
       }; }`,
    context,
  );
};
const pageMap = {
  prototype: {
    get() {
      throw new TypeError(`get method called on incompatible ${types.isProxy(this) ? "Proxy" : "Object"}`);
    },
  },
};

function describer() {
  const context = vm.createContext({ XPCNativeWrapper, window: { wrappedJSObject: { Map: pageMap } }, exportFunction: call => call });
  seeNative(context);
  vm.runInContext(read("describe.js"), context);
  return { all: values => plain(context.FetchDescribe.all(values)), run: code => vm.runInContext(code, context) };
}

test("plain values are told as they are", () => {
  const { all } = describer();
  assert.deepEqual(
    all(["hi", 1, -0, 10n, true, null, undefined, Symbol("s")]).map(({ kind, text }) => `${kind} ${text}`),
    ["string hi", "number 1", "number -0", "number 10n", "boolean true", "null null", "undefined undefined", "symbol Symbol(s)"],
  );
});

test("objects are told with their properties, and never by running their code", () => {
  const { all, run } = describer();
  const [user] = all([
    run(`class User { constructor() { this.name = "ada"; this.roles = ["admin", "dev"]; this.go = () => 1; } }
      const user = new User();
      Object.defineProperty(user, "secret", { get() { throw new Error("read") }, enumerable: true });
      user.self = user;
      user`),
  ]);
  assert.equal(user.text, "User");
  assert.deepEqual(
    user.properties.map(({ name, value }) => `${name}: ${value.kind} ${value.text}`),
    ["name: string ada", "roles: array Array(2)", "go: function ƒ ()", "secret: getter (…)", "self: circular [Circular]"],
  );
  assert.equal(user.properties[1].value.properties[1].value.text, "dev");
});

test("a Proxy stays closed, as its traps are the page's", () => {
  const { all, run } = describer();
  const [closed, around] = all([
    run("new Proxy({ a: 1 }, new Proxy({}, { get() { throw new Error('looked at') } }))"),
    run("({ inner: new Proxy({}, new Proxy({}, { get() { throw new Error('looked at') } })) })"),
  ]);
  assert.deepEqual(closed, { kind: "object", text: "Proxy" });
  const others = all(run("[new Proxy([], {}), new Proxy(() => 1, {}), new Proxy(new Map(), {}), new (class Proxy {})()]"));
  assert.deepEqual(others.map(({ kind, properties }) => [kind, !!properties]), [
    ["object", false],
    ["object", false],
    ["object", false],
    ["object", true],
  ]);
  assert.equal(around.properties[0].value.text, "Proxy");
});

test("with nothing left to tell a Proxy by, every object stays closed", () => {
  const page = { Map: { prototype: { get: () => undefined } } };
  const context = vm.createContext({ XPCNativeWrapper, window: { wrappedJSObject: page }, exportFunction: call => call });
  vm.runInContext(read("describe.js"), context);
  assert.deepEqual(plain(context.FetchDescribe.all([{ a: 1 }, "text"])), [
    { kind: "object", text: "Proxy" },
    { kind: "string", text: "text" },
  ]);
});

test("maps, sets, dates, expressions and errors say what they are", () => {
  const { all, run } = describer();
  const [map, set, date, expression, error, nothing] = all(
    run(`[new Map([["k", 1]]), new Set(["v"]), new Date(0), /a+/gi, new TypeError("bad"), Object.create(null)]`),
  );
  assert.deepEqual([map.text, map.properties[0].name, map.properties[0].value.text], ["Map(1)", "k", "1"]);
  assert.deepEqual([set.text, set.properties[0].value.text], ["Set(1)", "v"]);
  assert.equal(date.text, "1970-01-01T00:00:00.000Z");
  assert.equal(expression.text, "/a+/gi");
  assert.equal(error.kind, "error");
  assert.match(error.text, /^TypeError: bad\n/);
  assert.equal(nothing.text, "Object");
});

test("an entry never comes to more than its limits", () => {
  const { all, run } = describer();
  const size = JSON.stringify(all(["a".repeat(1e6), "b".repeat(1e6)])).length;
  assert.ok(size < 5000, `${size}`);

  const [array] = all([run("Array.from({ length: 1e6 }, (_, i) => i)")]);
  assert.equal(array.properties.length, 50);
  assert.equal(array.omitted, 1e6 - 50);

  const [deep] = all([run("let o = {}; for (let i = 0; i < 100; i++) o = { o }; o")]);
  let levels = 0;
  for (let at = deep; at; at = at.properties?.[0]?.value) {
    levels++;
  }
  assert.equal(levels, 4);

  const wide = JSON.stringify(all([run("const w = d => d ? Array.from({ length: 50 }, () => w(d - 1)) : 0; w(4)")]));
  assert.ok(wide.length < 60_000, `${wide.length}`);
});

test("the console's own substitutions are made", () => {
  const { all } = describer();
  const texts = values => all(values).map(({ text }) => text);
  assert.deepEqual(texts(["%cBig%c %s has %d%%", "color: red", "", "ada", 5.7, "left"]), ["Big ada has 5%", "left"]);
  assert.deepEqual(texts(["100%", 1]), ["100%", "1"]);
  assert.deepEqual(texts(["%s and %s", "one"]), ["one and %s"]);
});

// page.js

/** A document with page.js in it. `connect` answers as background.js would. */
function openDocument({ isInspected = true, isLate = false } = {}) {
  const page = vm.createContext({});
  const heard = [];
  page.heard = heard;
  vm.runInContext(
    `globalThis.console = {};
     for (const name of ["log","info","warn","error","debug","trace","dir","dirxml","table","assert","count","countReset","time",
       "timeLog","timeEnd","group","groupCollapsed","groupEnd","clear"]) {
       console[name] = function (...values) { heard.push([name, ...values]); return this === console; };
     }`,
    page,
  );
  const listeners = new Map();
  const window = {
    wrappedJSObject: Object.assign(vm.runInContext("globalThis", page), { Map: pageMap }),
    addEventListener: (type, call) => listeners.set(type, call),
    removeEventListener: (type, call) => listeners.get(type) === call && listeners.delete(type),
  };
  const ports = [];
  let isGone = false;
  const context = vm.createContext({
    window,
    XPCNativeWrapper,
    Node: class Node {},
    performance,
    setTimeout,
    clearTimeout,
    exportFunction(call, target, { defineAs } = {}) {
      // As in Gecko: once the script is gone, calling into it throws.
      const exported = (...values) => {
        if (isGone) {
          throw new TypeError("can't access dead object");
        }
        return call(...values);
      };
      if (defineAs) {
        target[defineAs] = exported;
      }
      return exported;
    },
    browser: {
      runtime: {
        connect({ name }) {
          const [here, there] = portPair(name, null);
          ports.push(there);
          setImmediate(() => !there.isClosed && there.postMessage({ type: isInspected ? "inspected" : "stop" }));
          return here;
        },
      },
    },
  });
  seeNative(context);
  if (isLate) {
    vm.runInContext("globalThis.fetchDevConsoleIsLate = true", context);
  }
  const inject = () => ["describe.js", "page.js"].forEach(name => vm.runInContext(read(name), context));
  inject();
  return {
    ports,
    heard,
    inject,
    run: code => vm.runInContext(code, page),
    fire: (type, event = {}) => listeners.get(type)?.({ isTrusted: true, ...event }),
    listeners,
    end: () => (isGone = true),
  };
}

/** Everything the document told. */
function record(document) {
  const all = [];
  for (const port of document.ports) {
    port.onMessage.addListener(message => all.push(message));
  }
  return all;
}

test("what an inspected page logs is told, and the page's own console still has it", async () => {
  const document = openDocument();
  const all = record(document);
  assert.equal(document.run(`console.warn("careful", { a: 1 })`), true, "called as the page did");
  assert.equal(document.run(`const { log } = console; log("loose")`), false);
  assert.deepEqual(document.heard.map(([name]) => name), ["warn", "log"]);
  await pause(80);
  const entries = all.flatMap(message => message.entries);
  assert.deepEqual(entries.map(({ level, values }) => [level, values[0].text]), [
    ["warning", "careful"],
    ["log", "loose"],
  ]);
  assert.equal(entries[0].values[1].properties[0].name, "a");
});

test("the wrapped functions look like the engine's", () => {
  const document = openDocument();
  assert.match(document.run("Function.prototype.toString.call(console.log)"), /\[native code\]/);
  assert.deepEqual(plain(document.run("Object.getOwnPropertyNames(globalThis)")).filter(name => /fetch/i.test(name)), []);
});

test("a page in a tab that is not inspected has its console back, and nothing is told", async () => {
  const document = openDocument({ isInspected: false });
  const all = record(document);
  const wrapped = document.run("globalThis.kept = console.log");
  document.run(`kept("early")`);
  await pause(80);
  assert.notEqual(document.run("console.log"), wrapped);
  assert.deepEqual(all, []);
  assert.equal(document.ports[0].isClosed, true);
  assert.equal(document.listeners.has("error") || document.listeners.has("pagehide"), false);
});

test("once let go, functions the page kept go on working, also when the extension is gone", async () => {
  const document = openDocument();
  await settled();
  document.run("globalThis.kept = console.log; globalThis.before = console.log");
  document.run("const theirs = console.error; console.error = (...values) => theirs('[app]', ...values)");
  document.ports[0].postMessage({ type: "stop" });
  assert.equal(document.ports[0].isClosed, true);
  document.end();
  document.run(`kept("still here"); console.error("wrapped by the page")`);
  assert.deepEqual(plain(document.heard), [
    ["log", "still here"],
    ["error", "[app]", "wrapped by the page"],
  ]);
  assert.equal(document.run("console.log === before"), false);
});

test("a page kept for Back is let go while it is away, and inspected again when shown", async () => {
  const document = openDocument();
  await settled();
  document.fire("pagehide");
  assert.equal(document.ports[0].isClosed, true);
  document.fire("pageshow", { persisted: false });
  assert.equal(document.ports.length, 1);
  document.fire("pageshow", { persisted: true });
  assert.equal(document.ports[1].name, "back");
});

test("a page cannot switch it off, or play the engine", async () => {
  const document = openDocument();
  const all = record(document);
  document.fire("pagehide", { isTrusted: false });
  document.fire("error", { isTrusted: false, error: "made up" });
  document.run("console.log('still told')");
  await pause(80);
  assert.equal(document.ports[0].isClosed, false);
  assert.deepEqual(all.flatMap(({ entries }) => entries).map(({ values }) => values[0].text), ["still told"]);
});

test("whatever is logged is told, and its own text is never asked for", async () => {
  const document = openDocument();
  const all = record(document);
  document.run(`globalThis.ran = 0;
    console.log(Object.create(null));
    console.log({ toString() { ran++; return "x" } });
    console.count({ toString() { ran++; return "x" } });`);
  await pause(80);
  assert.equal(all.flatMap(({ entries }) => entries).length, 3);
  assert.equal(document.run("ran"), 0);
});

test("counts and timers go as the engine's do", async () => {
  const document = openDocument();
  const all = record(document);
  document.run("console.count('a'); console.count('a'); console.countReset('a'); console.count('a')");
  await pause(80);
  const texts = all.flatMap(({ entries }) => entries).map(({ values }) => values[0].text);
  assert.deepEqual(texts, ["a: 1", "a: 2", "a: 1"]);
});

test("it says whether the document is new or was open already", () => {
  assert.equal(openDocument().ports[0].name, "new");
  const late = openDocument({ isLate: true });
  assert.equal(late.ports[0].name, "open");
  late.inject();
  assert.equal(late.ports.length, 1, "in it only once");
});

test("a flood is counted, not told", async () => {
  const document = openDocument();
  const all = record(document);
  document.run("for (let i = 0; i < 5000; i++) console.log(i)");
  await pause(80);
  assert.equal(all[0].entries.length, 100);
  assert.equal(all[0].dropped, 4900);
  assert.equal(document.heard.length, 5000);
});

test("groups, counts, times and assertions are told as the console shows them", async () => {
  const document = openDocument();
  const all = record(document);
  document.run(`console.group("G"); console.count(); console.count(); console.groupEnd(); console.assert(true, "fine");
    console.assert(false, "wrong"); console.time("t"); console.timeEnd("t"); console.clear()`);
  await pause(80);
  const entries = all.flatMap(message => message.entries);
  assert.deepEqual(entries.map(({ action }) => action), [
    "group", "message", "message", "groupEnd", "message", "message", "clear",
  ]);
  const texts = entries.map(({ values }) => values.map(({ text }) => text).join(" "));
  assert.deepEqual(texts.slice(0, 5), ["G", "default: 1", "default: 2", "", "Assertion failed wrong"]);
  assert.match(texts[5], /^t: \d+\.\d ms$/);
});

test("errors nobody caught are told", async () => {
  const document = openDocument();
  const all = record(document);
  document.fire("error", { error: document.run("new Error('boom')"), filename: "https://a.example/x.js", lineno: 3, colno: 4 });
  document.fire("error", { error: null, message: "Script error.", filename: "" });
  document.fire("unhandledrejection", { reason: "no" });
  await pause(80);
  const entries = all.flatMap(message => message.entries);
  assert.deepEqual(entries.map(({ level }) => level), ["error", "error", "error"]);
  assert.equal(entries[0].source, "https://a.example/x.js:3:4");
  assert.match(entries[0].values[1].text, /^Error: boom/);
  assert.equal(entries[1].values[1].text, "Script error.");
});

test("what the user typed gets one way in, which is gone before it runs", async () => {
  const document = openDocument();
  const all = record(document);
  await settled();
  document.ports[0].postMessage({ type: "evaluate", name: "secret" });
  assert.deepEqual(all, [{ planted: "secret" }]);
  assert.equal(document.run("Object.keys(globalThis).includes('secret')"), false);
  document.run("secret(() => ({ there: typeof secret, sum: 1 + 1 }))");
  assert.deepEqual(all[1].value.properties.map(({ value }) => value.text), ["undefined", "2"]);
  document.ports[0].postMessage({ type: "evaluate", name: "next" });
  document.run("next(async () => { throw new RangeError('late') }, true)");
  await settled();
  assert.equal(all[3].isError, true);
  assert.match(all[3].value.text, /^RangeError: late/);
});

// background.js, network.js and storage.js

const EVENTS = [
  "onBeforeRequest",
  "onSendHeaders",
  "onHeadersReceived",
  "onBeforeRedirect",
  "onResponseStarted",
  "onCompleted",
  "onErrorOccurred",
];

/**
 * The engine's cookies, as ext-cookies.js of GeckoView 162 goes about them: a new one replaces the one of its name, domain,
 * path, store and partition, or only deletes it once expired. `remove`, which takes the first of a name, is not there to use.
 */
function cookieJar(cookies) {
  const kindOf = ({ name, domain, path, storeId, partitionKey }) =>
    [name, domain, path, storeId, partitionKey?.topLevelSite, partitionKey?.hasCrossSiteAncestor].join("|");
  return {
    kept: cookies,
    getAll: async ({ storeId, domain, partitionKey, ...more }) => {
      assert.deepEqual(plain({ partitionKey, more }), { partitionKey: {}, more: {} });
      return cookies
        .filter(cookie => cookie.storeId === storeId && `.${cookie.domain}`.endsWith(`.${domain}`))
        .map(cookie => structuredClone(cookie));
    },
    set: async ({ url, domain, expirationDate, partitionKey = null, ...more }) => {
      if (more.sameSite === "no_restriction" && !more.secure) {
        throw new Error(`Permission denied to set cookie ${more.value}`);
      }
      const hostOnly = domain === undefined;
      const cookie = plain({
        ...more, partitionKey, hostOnly,
        domain: hostOnly ? new URL(url).hostname : `.${domain}`,
        session: expirationDate === undefined, expirationDate,
      });
      const index = cookies.findIndex(one => kindOf(one) === kindOf(cookie));
      const isOver = expirationDate * 1000 <= Date.now();
      cookies.splice(index < 0 ? cookies.length : index, index < 0 ? 0 : 1, ...(isOver ? [] : [cookie]));
      return cookie;
    },
  };
}

const cookie = (name, value, more = {}) => ({
  name, value, domain: "example.com", hostOnly: true, path: "/", secure: false, httpOnly: false, sameSite: "unspecified",
  session: true, storeId: "firefox-default", partitionKey: null, ...more,
});

/** The background page, with the app at the other end of its port and `tabs`, of which the app means one. */
async function openBackground({ tabs = [1, 2], mine = 2, cookies = [], scripting = {} } = {}) {
  const [here, there] = portPair("native", null);
  const heard = [];
  there.onMessage.addListener(message => heard.push(message));
  const state = { mine, scripts: [], ran: [], filters: [], execute: () => [{ error: { message: "SyntaxError" } }] };
  const webRequest = Object.fromEntries(EVENTS.map(name => [name, eventOf()]));
  webRequest.filterResponseData = id => {
    const filter = { id, written: 0, isDisconnected: false };
    filter.write = data => (filter.written += data.byteLength);
    filter.disconnect = () => (filter.isDisconnected = true);
    state.filters.push(filter);
    return filter;
  };
  const browser = {
    runtime: {
      connectNative(app) {
        assert.equal(app, "org.iloni.fetch.devconsole");
        return here;
      },
      onConnect: eventOf(),
    },
    tabs: {
      query: async () => tabs.map(id => ({ id })),
      update: async (id, properties) => {
        assert.deepEqual(plain(properties), { active: false });
        if (id !== state.mine) {
          throw new Error("tabs.update is not supported");
        }
      },
      onRemoved: eventOf(),
      onCreated: eventOf(),
    },
    scripting: {
      registerContentScripts: async scripts => state.scripts.push(...plain(scripts)),
      unregisterContentScripts: async () => (state.scripts = []),
      executeScript: async ({ target }) => state.ran.push(plain(target)),
    },
    userScripts: { execute: async injection => state.execute(injection) },
    webRequest,
    cookies: cookieJar(cookies),
    publicSuffix: { getDomain: host => (/^[\d.]+$|^\[/.test(host) ? host : host.split(".").slice(-2).join(".")) },
  };
  Object.assign(browser.scripting, scripting);
  const context = vm.createContext({
    browser, crypto, setTimeout, clearTimeout, TextDecoder, URLSearchParams, URL,
  });
  for (const name of ["describe.js", "network.js", "storage.js", "background.js"]) {
    vm.runInContext(read(name), context);
  }
  const app = there;
  return {
    app,
    heard,
    state,
    webRequest,
    browser,
    async attach(id = 1) {
      app.postMessage({ type: "attach", id });
      await settled();
    },
    connect({
      tab = mine, frameId = 0, name = "new", url = "https://example.com/", origin = "https://example.com", documentId = "d1",
      isPrivate = false, storeId = isPrivate ? "firefox-private" : "firefox-default",
    } = {}) {
      const sender = { tab: { id: tab, incognito: isPrivate, cookieStoreId: storeId }, frameId, url, origin, documentId };
      const [document, port] = portPair(name, sender);
      const got = [];
      document.onMessage.addListener(message => got.push(message));
      browser.runtime.onConnect.fire(port);
      return { ...document, got };
    },
    listening: () => EVENTS.filter(name => webRequest[name].listeners.size),
    of: type => heard.filter(message => message.type === type),
  };
}

const request = (requestId, more = {}) => ({
  requestId, url: `https://example.com/${requestId}`, method: "GET", type: "xmlhttprequest", frameId: 0, timeStamp: 1000, ...more,
});
const headers = (type, more = []) => ({
  statusCode: 200, statusLine: "HTTP/1.1 200 OK", responseHeaders: [{ name: "Content-Type", value: type }, ...more],
});

test("nothing is watched until the app attaches, and nothing after it detaches", async () => {
  const background = await openBackground();
  assert.deepEqual(background.listening(), []);
  assert.deepEqual(background.connect().got, [{ type: "stop" }]);

  await background.attach();
  assert.deepEqual(background.heard, [{ type: "attached", id: 1 }]);
  assert.deepEqual(background.listening(), EVENTS);
  for (const name of EVENTS) {
    const [listener] = background.webRequest[name].listeners;
    assert.equal(listener.more[0].tabId, 2, name);
  }
  assert.equal(background.state.scripts[0].persistAcrossSessions, false);
  assert.deepEqual(background.state.ran.map(({ tabId }) => tabId), [2, 2]);

  const document = background.connect();
  background.webRequest.onBeforeRequest.fire(request("9", { type: "script" }));
  background.webRequest.onHeadersReceived.fire(request("9", { type: "script", ...headers("text/javascript") }));
  document.onMessage.addListener(({ type }) => type === "stop" && document.disconnect());
  background.app.postMessage({ type: "detach" });
  await settled();
  assert.deepEqual(document.got, [{ type: "inspected" }, { type: "stop" }]);
  assert.deepEqual(background.heard.at(-1), { type: "detached" });
  assert.deepEqual(background.listening(), []);
  assert.deepEqual(background.state.scripts, []);
  assert.equal(background.state.filters[0].isDisconnected, true);
});

test("another tab's documents are turned away, and what they say is not heard", async () => {
  const background = await openBackground();
  await background.attach();
  const other = background.connect({ tab: 1 });
  assert.deepEqual(other.got, [{ type: "stop" }]);
  other.postMessage({ entries: [{ level: "log", values: [] }], dropped: 0 });
  await pause(80);
  assert.deepEqual(background.of("console"), []);
  assert.deepEqual(background.of("navigated"), []);
});

test("no document can ask for anything", async () => {
  const background = await openBackground();
  let executed = 0;
  background.state.execute = () => [{ result: ++executed }];
  await background.attach();
  const document = background.connect({ name: "open" });
  for (const message of [{ type: "evaluate", code: "1", ask: 1 }, { type: "body", request: "1.0", ask: 1 }, { type: "attach", id: 5 }]) {
    document.postMessage(message);
  }
  await settled();
  assert.equal(executed, 0);
  assert.deepEqual(document.got, [{ type: "inspected" }]);
  assert.deepEqual(background.of("answer"), []);
});

test("frames are told apart, and only the page itself is a navigation", async () => {
  const background = await openBackground();
  await background.attach();
  background.webRequest.onBeforeRequest.fire(request("1", { type: "main_frame" }));
  const page = background.connect({ url: "https://example.com/next" });
  background.connect({ name: "open" });
  const frame = background.connect({ frameId: 7, origin: "https://ads.example" });
  assert.deepEqual(background.of("navigated"), [
    { type: "navigated", id: 1, url: "https://example.com/next", request: "1.0" },
  ]);
  background.connect({ name: "back" });
  assert.equal(background.of("navigated")[1].request, null, "none was asked for");
  page.postMessage({ entries: [{ level: "log", values: [] }], dropped: 0 });
  frame.postMessage({ entries: [{ level: "log", values: [], frame: "https://example.com" }], dropped: 3 });
  await pause(80);
  const [message] = background.of("console");
  assert.deepEqual(message.entries.map(({ frame }) => frame), [null, "https://ads.example"]);
  assert.equal(message.dropped, 3);
});

test("a request is told from start to end, once for each address", async () => {
  const background = await openBackground();
  await background.attach();
  const { webRequest } = background;
  const bytes = new TextEncoder().encode("{}").buffer;
  webRequest.onBeforeRequest.fire(request("5", { method: "POST", requestBody: { formData: { "a b": ["1", "2"] } } }));
  webRequest.onSendHeaders.fire(request("5", { timeStamp: 1010, requestHeaders: [{ name: "Cookie", value: "s=1" }] }));
  webRequest.onHeadersReceived.fire(request("5", { ...headers("text/html"), statusCode: 302 }));
  webRequest.onBeforeRedirect.fire(request("5", { statusCode: 302, redirectUrl: "https://example.com/new", timeStamp: 1020 }));
  webRequest.onBeforeRequest.fire(request("5", { url: "https://example.com/new" }));
  webRequest.onHeadersReceived.fire(request("5", headers("application/json; charset=utf-8", [{ name: "Content-Length", value: "300" }])));
  webRequest.onResponseStarted.fire(request("5", { statusCode: 200, fromCache: false, timeStamp: 1030 }));
  const [filter] = background.state.filters;
  assert.equal(background.state.filters.length, 1, "none for a redirect");
  filter.ondata({ data: bytes });
  assert.equal(filter.written, 2, "the page has it");
  filter.onstop();
  webRequest.onCompleted.fire(request("5", { statusCode: 200, responseSize: 0, requestSize: 0, timeStamp: 1040 }));
  await pause(80);
  const [first, second] = background.of("network").at(-1).requests;
  assert.deepEqual([first.id, first.state, first.redirectUrl], ["5.0", "redirected", "https://example.com/new"]);
  assert.equal(first.payload.text, "a+b=1&a+b=2");
  assert.deepEqual([second.id, second.state, second.hasBody, second.responseSize], ["5.1", "done", true, 300]);

  background.app.postMessage({ type: "body", request: "5.1", ask: 8 });
  assert.deepEqual(background.of("answer"), [{ type: "answer", ask: 8, answer: { text: "{}", isCut: false } }]);
  background.app.postMessage({ type: "body", request: "nope", ask: 9 });
  assert.equal(background.of("answer")[1].answer, null);
});

test("only text is read along with, and never a download, a stream of events or media", async () => {
  const background = await openBackground();
  await background.attach();
  const { webRequest, state } = background;
  const attachment = [{ name: "content-disposition", value: "attachment; filename=a.txt" }];
  const cases = [
    ["xmlhttprequest", headers("text/event-stream"), false],
    ["xmlhttprequest", headers("application/octet-stream"), false],
    ["xmlhttprequest", headers("text/plain", attachment), false],
    ["media", headers("text/plain"), false],
    ["image", headers("image/svg+xml"), false],
    ["xmlhttprequest", headers("application/vnd.api+json"), true],
    ["main_frame", headers("text/html"), true],
    ["stylesheet", headers("text/css"), true],
  ];
  for (const [index, [type, answer, isRead]] of cases.entries()) {
    const before = state.filters.length;
    webRequest.onBeforeRequest.fire(request(`${index}`, { type }));
    webRequest.onHeadersReceived.fire(request(`${index}`, { type, ...answer }));
    assert.equal(state.filters.length - before, isRead ? 1 : 0, JSON.stringify([type, answer.responseHeaders]));
  }
});

test("a long body is let go once enough of it is kept, and the oldest ones make room", async () => {
  const background = await openBackground();
  await background.attach();
  const { webRequest, state, app } = background;
  const respond = id => {
    webRequest.onBeforeRequest.fire(request(id));
    webRequest.onHeadersReceived.fire(request(id, headers("text/plain")));
    const filter = state.filters.at(-1);
    for (let part = 0; part < 3 && !filter.isDisconnected; part++) {
      filter.ondata({ data: new Uint8Array(40 * 1024).fill(97).buffer });
    }
    return filter;
  };
  const filter = respond("0");
  assert.equal(filter.written, 80 * 1024, "all it had, to the page");
  assert.equal(filter.isDisconnected, true);
  app.postMessage({ type: "body", request: "0.0", ask: 1 });
  const { answer } = background.of("answer")[0];
  assert.deepEqual([answer.text.length, answer.isCut], [64 * 1024, true]);

  for (let id = 1; id <= 40; id++) {
    respond(`${id}`);
  }
  app.postMessage({ type: "body", request: "0.0", ask: 2 });
  app.postMessage({ type: "body", request: "40.0", ask: 3 });
  assert.equal(background.of("answer")[1].answer, null);
  assert.equal(background.of("answer")[2].answer.text.length, 64 * 1024);
});

test("typed code is tried as an expression, then as a script", async () => {
  const background = await openBackground();
  await background.attach();
  const document = background.connect({ name: "open" });
  document.onMessage.addListener(({ type, name }) => type === "evaluate" && document.postMessage({ planted: name }));
  const ran = [];
  background.state.execute = ({ js, world, target }) => {
    assert.deepEqual([world, plain(target)], ["MAIN", { tabId: 2, documentIds: ["d1"] }]);
    const [{ code }] = js;
    ran.push(code);
    const name = /^window\.(fetch\w+)\(/.exec(code)?.[1];
    if (name && !code.includes("let")) {
      document.postMessage({ evaluated: name, isError: false, value: { kind: "number", text: "2" } });
      return [{ result: undefined }];
    }
    return name ? [{ error: new SyntaxError("no expression") }] : [{ result: 6 }];
  };
  background.app.postMessage({ type: "evaluate", code: "1 + 1", ask: 1 });
  await settled();
  background.app.postMessage({ type: "evaluate", code: "let z = 5; z + 1", ask: 2 });
  await settled();
  background.app.postMessage({ type: "evaluate", code: "function f() {}", ask: 3 });
  await settled();
  assert.deepEqual(background.of("answer").map(({ answer }) => answer.value.text), ["2", "6", "6"]);
  background.app.postMessage({ type: "evaluate", code: "await 1", ask: 4 });
  await settled();
  assert.match(ran.pop(), /\(async \(\) => \[\(\nawait 1\n\)\], true\)$/);
  assert.equal(ran.length, 5);
  // The way in that no expression used is gone before the script runs.
  const [, name] = /^window\.(fetch\w+)\(/.exec(ran[1]);
  assert.deepEqual(ran.slice(2), [`delete window.${name}`, "let z = 5; z + 1", "function f() {}"]);
});

test("typed code never runs a second time once it could have begun", async () => {
  const background = await openBackground();
  await background.attach();
  const document = background.connect({ name: "open" });
  document.onMessage.addListener(({ type, name }) => type === "evaluate" && document.postMessage({ planted: name }));
  let ran = 0;
  background.state.execute = () => {
    ran++;
    throw new Error("Invalid document");
  };
  background.app.postMessage({ type: "evaluate", code: "send()", ask: 1 });
  await settled();
  background.state.execute = () => [{ error: new TypeError("no function"), result: ran++ }];
  background.app.postMessage({ type: "evaluate", code: "send()", ask: 2 });
  await settled();
  assert.deepEqual(background.of("answer").map(({ answer }) => answer?.isError ?? null), [null, true]);
  assert.equal(ran, 2);
});

test("a page that hangs does not hold up the next one", async () => {
  const background = await openBackground();
  background.browser.scripting.executeScript = () => new Promise(() => {});
  background.app.postMessage({ type: "attach", id: 1 });
  background.app.postMessage({ type: "attach", id: 2 });
  await pause(2200);
  assert.deepEqual(background.of("attached").at(-1), { type: "attached", id: 2 });
});

test("a script whose value cannot leave the page has still run", async () => {
  const background = await openBackground();
  await background.attach();
  background.connect({ name: "open" });
  background.state.execute = () => {
    throw new Error("Script '<anonymous code>' result is non-structured-clonable data");
  };
  background.app.postMessage({ type: "evaluate", code: "function f() {} f", ask: 1 });
  await settled();
  assert.deepEqual(background.of("answer")[0].answer, { isError: false, value: { kind: "object", text: "Object" } });
});

test("a tab whose process ended is attached to again once it is back", async () => {
  const background = await openBackground();
  await background.attach();
  background.state.mine = null;
  background.browser.tabs.onRemoved.fire(2);
  await settled();
  assert.deepEqual(background.heard.at(-1), { type: "interrupted", id: 1 });
  assert.deepEqual(background.listening(), []);
  background.state.mine = 1;
  background.browser.tabs.onCreated.fire({ id: 1 });
  await settled();
  assert.deepEqual(background.heard.at(-1), { type: "attached", id: 1 });
  const [listener] = background.webRequest.onCompleted.listeners;
  assert.equal(listener.more[0].tabId, 1);
});

test("a tab that is slow to say it is the one is asked again", async () => {
  const background = await openBackground();
  const { update } = background.browser.tabs;
  background.browser.tabs.update = () => new Promise(() => {});
  background.app.postMessage({ type: "attach", id: 1 });
  await pause(1100);
  assert.deepEqual(background.heard, []);
  background.browser.tabs.update = update;
  await pause(400);
  assert.deepEqual(background.heard, [{ type: "attached", id: 1 }]);
});

test("a tab is no longer looked for once the app has let go of it", async () => {
  const background = await openBackground({ mine: null });
  await background.attach();
  background.app.postMessage({ type: "detach", id: 1 });
  await settled();
  background.state.mine = 2;
  await pause(400);
  assert.deepEqual(background.heard, [{ type: "detached", id: 1 }]);
  assert.deepEqual(background.state.scripts, []);
});

// storage.js

/** Attached to a page, with `ask` as the app does and the cookies left in the engine as `name=value`. */
async function openStorage({ cookies = [], page = {}, ...more } = {}) {
  const background = await openBackground({ cookies, ...more });
  await background.attach();
  const document = background.connect(page);
  let ask = 0;
  return {
    background,
    document,
    cookies,
    kept: () => cookies.map(({ name, value }) => `${name}=${value}`),
    async ask(action, area, details = {}) {
      background.app.postMessage({ type: "storage", ask: ++ask, action, area, ...details });
      await settled();
      return background.of("answer").find(message => message.ask === ask)?.answer;
    },
    change(area, change, document = "d1") {
      return this.ask("change", area, { document, change });
    },
  };
}

test("a page's own cookies are listed, and no other site's or partition's", async () => {
  const own = { topLevelSite: "https://example.com", hasCrossSiteAncestor: false };
  const { ask } = await openStorage({
    page: { url: "https://www.example.com/a?b" },
    cookies: [
      cookie("z", "host", { domain: "www.example.com", path: "/elsewhere", httpOnly: true }),
      cookie("a", "site", { domain: ".example.com", hostOnly: false, secure: true, session: false, expirationDate: 5e9 }),
      cookie("p", "own", { domain: "www.example.com", secure: true, partitionKey: own }),
      cookie("not", "the site's host alone", {}),
      cookie("not", "a sister's", { domain: ".api.example.com", hostOnly: false }),
      cookie("not", "in another site", { domain: "www.example.com", partitionKey: { ...own, topLevelSite: "https://b.example" } }),
      cookie("not", "in itself within another", { domain: "www.example.com", partitionKey: { ...own, hasCrossSiteAncestor: true } }),
      cookie("not", "by its other scheme", { domain: "www.example.com", partitionKey: { ...own, topLevelSite: "http://example.com" } }),
      cookie("not", "the private one", { domain: "www.example.com", storeId: "firefox-private" }),
    ],
  });
  const { document, host, entries, omitted } = await ask("list", "cookies");
  assert.deepEqual([document, host, omitted], ["d1", "www.example.com", 0]);
  assert.deepEqual(entries.map(({ name, value }) => `${name}=${value}`), ["a=site", "p=own", "z=host"]);
  assert.deepEqual(entries[0], {
    name: "a", value: "site", domain: "example.com", isHostOnly: false, path: "/", isSecure: true, isHttpOnly: false,
    sameSite: "unspecified", expires: 5e12, isPartitioned: false,
  });
  assert.deepEqual([entries[1].isPartitioned, entries[2].isHttpOnly, entries[2].expires], [true, true, null]);
});

test("a private tab reads and writes the private cookies alone, and a regular one the regular", async () => {
  for (const isPrivate of [true, false]) {
    const cookies = [cookie("s", "regular"), cookie("s", "private", { storeId: "firefox-private" })];
    const storage = await openStorage({ cookies, page: { isPrivate } });
    const mine = isPrivate ? "private" : "regular";
    const { entries } = await storage.ask("list", "cookies");
    assert.deepEqual(entries.map(({ value }) => value), [mine]);
    const edited = { ...entries[0], value: "edited" };
    assert.deepEqual(await storage.change("cookies", { change: "put", entry: edited, replaced: entries[0] }), { outcome: "done" });
    const added = { ...entries[0], name: "new" };
    assert.deepEqual(await storage.change("cookies", { change: "put", entry: added, replaced: null }), { outcome: "done" });
    const others = isPrivate ? "s=regular" : "s=private";
    assert.equal(storage.kept().includes(others), true);
    assert.deepEqual(await storage.change("cookies", { change: "clear" }), { outcome: "done" });
    assert.deepEqual(storage.kept(), [others]);
  }
});

test("a tab whose store is not known for sure is left alone", async () => {
  for (const page of [{ isPrivate: true, storeId: "firefox-default" }, { storeId: "firefox-private" }, { storeId: "firefox-container-1" }]) {
    const storage = await openStorage({ cookies: [cookie("s", "1"), cookie("s", "2", { storeId: "firefox-private" })], page });
    assert.equal(await storage.ask("list", "cookies"), null);
    assert.deepEqual(await storage.change("cookies", { change: "clear" }), { outcome: "refused" });
    assert.equal(storage.cookies.length, 2);
  }
});

test("an edited cookie keeps everything else it has", async () => {
  const before = cookie("id", "old", {
    secure: true, httpOnly: true, sameSite: "no_restriction", session: false, expirationDate: 5e9, path: "/app",
    partitionKey: { topLevelSite: "https://example.com", hasCrossSiteAncestor: false },
  });
  const twin = cookie("id", "not partitioned", { path: "/app" });
  const storage = await openStorage({ cookies: [twin, structuredClone(before)] });
  const old = (await storage.ask("list", "cookies")).entries.find(({ isPartitioned }) => isPartitioned);
  const answer = await storage.change("cookies", { change: "put", entry: { ...old, value: "new" }, replaced: old });
  assert.deepEqual(answer, { outcome: "done" });
  assert.deepEqual(storage.cookies, [twin, { ...before, value: "new" }]);
});

test("of several cookies with one name only the one that is meant is deleted or replaced", async () => {
  const cookies = [
    cookie("id", "deep", { path: "/app" }),
    cookie("id", "host"),
    cookie("id", "site", { domain: ".example.com", hostOnly: false }),
  ];
  const storage = await openStorage({ cookies, page: { url: "https://example.com/app/x" } });
  const { entries } = await storage.ask("list", "cookies");
  const host = entries.find(({ value }) => value === "host");
  assert.deepEqual(await storage.change("cookies", { change: "delete", entry: host }), { outcome: "done" });
  assert.deepEqual(storage.kept(), ["id=deep", "id=site"]);

  const site = entries.find(({ value }) => value === "site");
  const renamed = { ...site, name: "other" };
  assert.deepEqual(await storage.change("cookies", { change: "put", entry: renamed, replaced: site }), { outcome: "done" });
  assert.deepEqual(storage.kept(), ["id=deep", "other=site"]);
});

test("a cookie never takes the place of another by surprise, and what is refused leaves the old one", async () => {
  const storage = await openStorage({ cookies: [cookie("a", "1", { secure: true }), cookie("b", "2")] });
  const [a] = (await storage.ask("list", "cookies")).entries;
  const put = (more, replaced = a) => storage.change("cookies", { change: "put", entry: { ...a, ...more }, replaced });
  assert.deepEqual(await put({ name: "b" }), { outcome: "exists" });
  assert.deepEqual(await put({ value: "new" }, null), { outcome: "exists" });
  for (const refused of [
    { name: "c", sameSite: "no_restriction", isSecure: false },
    { name: "c", domain: "com", isHostOnly: false },
    { name: "c", domain: "other.example" },
    { name: "c", domain: "sub.example.com", isHostOnly: false },
    { name: "c", expires: 1 },
    { name: "c;d" },
    { name: "c=d" },
    { value: "1; b=3" },
    { value: "1\r\n" },
    { path: "/; Secure" },
    { name: "__Host-c", isHostOnly: false },
    { name: "__Secure-c", isSecure: false },
    { name: "c", isPartitioned: true, isSecure: false },
  ]) {
    assert.deepEqual(await put(refused), { outcome: "refused" }, JSON.stringify(refused));
  }
  assert.deepEqual(storage.kept(), ["a=1", "b=2"]);
});

test("what is asked of a page that is gone goes nowhere", async () => {
  let executed = 0;
  const scripting = { executeScript: async () => [{ result: ++executed && { outcome: "done" } }] };
  const storage = await openStorage({ cookies: [cookie("a", "1")], scripting });
  const [entry] = (await storage.ask("list", "cookies")).entries;
  const put = { change: "put", entry: { ...entry, value: "2" }, replaced: entry };
  executed = 0;

  // The same address, loaded again.
  storage.document.disconnect();
  assert.deepEqual(await storage.change("cookies", put), { outcome: "gone" }, "while there is none");
  storage.background.connect({ documentId: "d2" });
  assert.deepEqual(await storage.change("cookies", put), { outcome: "gone" });
  assert.deepEqual(await storage.change("cookies", { change: "clear" }), { outcome: "gone" });
  assert.deepEqual(await storage.change("local", { change: "clear" }), { outcome: "gone" });
  assert.equal(await storage.ask("value", "local", { document: "d1", name: "a" }), null);
  assert.equal(await storage.ask("change", "cookies", { change: put }), null, "one that names none is for none");
  // Another tab, or a frame, does not make up for it.
  storage.background.connect({ tab: 1, documentId: "d1" });
  storage.background.connect({ frameId: 5, documentId: "d1" });
  assert.deepEqual(await storage.change("cookies", put), { outcome: "gone" });
  assert.deepEqual(storage.kept(), ["a=1"]);
  assert.equal(executed, 0);

  assert.deepEqual(await storage.change("cookies", put, "d2"), { outcome: "done" });
  storage.background.app.postMessage({ type: "detach", id: 2 });
  assert.equal(await storage.ask("list", "cookies"), null);
});

test("pages that are none of the web, or cannot store anything, are not asked", async () => {
  const storage = await openStorage({ page: { url: "about:blank" }, cookies: [cookie("a", "1")] });
  assert.equal(await storage.ask("list", "cookies"), null);
});

/** Gecko's Storage, whose items can be read as its properties. */
class Storage {
  constructor(items = {}, room = Infinity) {
    this.items = new Map(Object.entries(items));
    this.room = room;
    Object.assign(this, items);
  }
  getItem(name) { return this.items.get(name) ?? null; }
  key(index) { return Array.from(this.items.keys())[index] ?? null; }
  removeItem(name) { this.items.delete(name); }
  clear() { this.items.clear(); }
  setItem(name, value) {
    if (value.length > this.room) {
      throw new Error("QuotaExceededError");
    }
    this.items.set(name, value);
  }
}

/** `window` and the time as the page's document has them, for what storage.js runs there. */
function inPage({ window, now = () => Date.now() }) {
  const asked = [];
  return {
    asked,
    executeScript: async ({ target, func, args }) => {
      asked.push(plain(target));
      if (!args) {
        return [];
      }
      const context = vm.createContext({ window, Storage, Date: { now } });
      return [{ result: structuredClone(vm.runInContext(`(${func})`, context)(...structuredClone(args))) }];
    },
  };
}

test("items are listed, read and changed in the page's own document", async () => {
  const localStorage = new Storage({ b: "2", getItem: "a method's name", long: "x".repeat(70_000), ["k".repeat(1025)]: "" });
  const page = inPage({ window: { localStorage, sessionStorage: new Storage({ s: "1" }) } });
  const storage = await openStorage({ scripting: { executeScript: page.executeScript } });
  const { document, entries, omitted } = await storage.ask("list", "local");
  assert.deepEqual([document, omitted], ["d1", 1]);
  assert.deepEqual(entries.map(({ name, value, isCut }) => [name, value.length, isCut]), [
    ["b", 1, false], ["getItem", 15, false], ["long", 1024, true],
  ]);
  assert.deepEqual(page.asked.at(-1), { tabId: 2, documentIds: ["d1"] });
  const long = await storage.ask("value", "local", { document: "d1", name: "long" });
  assert.deepEqual([long.text.length, long.isCut], [64 * 1024, true]);
  assert.deepEqual(await storage.ask("value", "local", { document: "d1", name: "none" }), {});

  const put = (entry, replaced = null) => storage.change("local", { change: "put", entry, replaced });
  assert.deepEqual(await put({ name: "b", value: "new" }), { outcome: "exists" });
  assert.deepEqual(await put({ name: "b", value: "new" }, { name: "getItem" }), { outcome: "exists" });
  assert.deepEqual(await put({ name: "b", value: "new" }, { name: "b" }), { outcome: "done" });
  assert.deepEqual(await put({ name: "c", value: "moved" }, { name: "b" }), { outcome: "done" });
  assert.deepEqual(await storage.change("local", { change: "delete", entry: { name: "getItem" } }), { outcome: "done" });
  assert.deepEqual(Array.from(localStorage.items.keys()).filter(name => name.length < 9), ["long", "c"]);
  localStorage.room = 3;
  assert.deepEqual(await put({ name: "d", value: "1234" }, { name: "c" }), { outcome: "full" });
  assert.equal(localStorage.items.get("c"), "moved");

  assert.deepEqual(await storage.change("session", { change: "clear" }), { outcome: "done" });
  assert.deepEqual((await storage.ask("list", "session")).entries, []);
  assert.equal(localStorage.items.size, 3, "the other is as it was");
});

test("a page that was too busy does not make the change later", async () => {
  const localStorage = new Storage({ a: "1" });
  const { executeScript } = inPage({ window: { localStorage }, now: () => Date.now() + 9_000 });
  const storage = await openStorage({ scripting: { executeScript } });
  assert.deepEqual(await storage.change("local", { change: "clear" }), { outcome: "late" });
  assert.equal(localStorage.items.size, 1);
});

test("a page that may not store anything says so", async () => {
  const window = { get localStorage() { throw new Error("SecurityError"); }, sessionStorage: null };
  const storage = await openStorage({ scripting: { executeScript: inPage({ window }).executeScript } });
  assert.equal((await storage.ask("list", "local")).isBlocked, true);
  assert.equal((await storage.ask("list", "session")).isBlocked, true);
  assert.deepEqual(await storage.change("local", { change: "clear" }), { outcome: "refused" });
});

test("right after attaching, the page's word that it is there is waited for", async () => {
  const background = await openBackground({ cookies: [cookie("a", "1")] });
  await background.attach();
  background.app.postMessage({ type: "storage", ask: 1, action: "list", area: "cookies" });
  await settled();
  assert.deepEqual(background.of("answer"), []);
  background.connect({ name: "open" });
  await settled();
  assert.equal(background.of("answer")[0].answer.entries.length, 1);
});
