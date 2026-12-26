"use strict";

// One document's side of the dev console: tells background.js what the page logs and what goes wrong
// in it, while its tab is inspected. A document that starts while any tab is inspected runs this
// before its own scripts, so nothing is missed. It asks whether the tab is the one, and if not takes
// itself out again at once, with nothing sent.
//
// The page's console functions become Proxies made in the page's own world, whose one trap is this
// script's. The page cannot see the trap or reach the port, and to it the functions look like the
// engine's. Pages keep references to them for good (`const log = console.log`), and calling into a
// script whose extension is gone throws, so letting go takes the trap out of the Proxy: whoever still has
// one calls straight through to the original.
//
// Bump the manifest's version with any change in this directory, or installed copies stay.
(() => {
  // Injected again into a document that has it: the tab is inspected again.
  if (globalThis.fetchDevConsole) {
    globalThis.fetchDevConsole.start("open");
    return;
  }

  const LEVELS = {
    log: "log",
    info: "info",
    warn: "warning",
    error: "error",
    debug: "debug",
    trace: "log",
    dir: "log",
    dirxml: "log",
    table: "log",
    assert: "error",
    count: "log",
    countReset: null,
    time: null,
    timeLog: "log",
    timeEnd: "log",
    group: "log",
    groupCollapsed: "log",
    groupEnd: "log",
    clear: "log",
  };
  const ACTIONS = { group: "group", groupCollapsed: "group", groupEnd: "groupEnd", clear: "clear" };
  /** At most this many entries are kept of each turn; a flood is counted, not pictured. */
  const MAX_ENTRIES = 100;
  const FLUSH_MS = 50;

  const page = window.wrappedJSObject;
  const own = value =>
    (typeof value === "object" && value !== null) || typeof value === "function" ? XPCNativeWrapper.unwrap(value) : value;
  /** The page's array as this script's own; `Array.from` would run the page's iterator. */
  const listOf = values => {
    const list = [];
    for (let index = 0; index < values.length; index++) {
      list.push(values[index]);
    }
    return list;
  };
  let port = null;
  /** Whether background.js has said that this tab is the one. Until then entries wait. */
  let isInspected = false;
  let wrapped = [];
  let entries = [];
  let dropped = 0;
  let timer = 0;
  const counts = new Map();
  const timers = new Map();

  /** The page's own line that is running, told by its stack without this script's frames. */
  function source() {
    const frame = (new Error().stack || "").split("\n").find(line => /@(https?|blob|data|file):/.test(line));
    return frame ? frame.slice(frame.indexOf("@") + 1) : "";
  }

  function add(level, read, { action = "message", from = source() } = {}) {
    if (entries.length >= MAX_ENTRIES) {
      dropped++;
    } else {
      entries.push({ level, action, time: Date.now(), source: from.slice(0, 2048), values: read() });
    }
    timer ||= setTimeout(flush, FLUSH_MS);
  }

  function flush() {
    timer = clearTimeout(timer) || 0;
    if (!isInspected || (!entries.length && !dropped)) {
      return;
    }
    port?.postMessage({ entries, dropped });
    entries = [];
    dropped = 0;
  }

  /** What a count or timer is called; an object's own text would run the page's code. */
  const labelOf = ([label]) => (label === undefined ? "default" : FetchDescribe.one(label).text);

  function onCall(method, values) {
    switch (method) {
      case "assert":
        if (!values[0]) {
          add("error", () => FetchDescribe.all(["Assertion failed", ...values.slice(1)]));
        }
        return;
      case "count": {
        const label = labelOf(values);
        counts.set(label, (counts.get(label) || 0) + 1);
        add("log", () => FetchDescribe.all([`${label}: ${counts.get(label)}`]));
        return;
      }
      case "countReset":
        counts.delete(labelOf(values));
        return;
      case "time": {
        // One that is running goes on, as the engine's does.
        const label = labelOf(values);
        if (!timers.has(label)) {
          timers.set(label, performance.now());
        }
        return;
      }
      case "timeLog":
      case "timeEnd": {
        const label = labelOf(values);
        if (timers.has(label)) {
          const took = `${label}: ${(performance.now() - timers.get(label)).toFixed(1)} ms`;
          add("log", () => FetchDescribe.all([took, ...values.slice(1)]));
        }
        if (method === "timeEnd") {
          timers.delete(label);
        }
        return;
      }
      case "trace": {
        const stack = (new Error().stack || "").split("\n").filter(line => !line.includes("moz-extension:"));
        add("log", () => FetchDescribe.all([...values, `console.trace\n${stack.join("\n").trimEnd()}`]));
        return;
      }
      default:
        add(LEVELS[method], () => FetchDescribe.all(values), { action: ACTIONS[method] });
    }
  }

  function wrap() {
    for (const method of Object.keys(LEVELS)) {
      try {
        const console = page.console;
        const original = console[method];
        if (typeof original !== "function") {
          continue;
        }
        const handler = new page.Object();
        const trap = (target, self, values) => {
          // First, as the page may look at the time or throw something of its own.
          const result = Reflect.apply(own(target), own(self), own(values));
          try {
            onCall(method, listOf(own(values)));
          } catch {
            // Whatever could not be pictured, the page has had its call.
          }
          return result;
        };
        exportFunction(trap, handler, { defineAs: "apply" });
        const proxy = new page.Proxy(original, handler);
        console[method] = proxy;
        wrapped.push({ console, method, original, proxy, handler });
      } catch {
        // A console the page has locked stays as it is.
      }
    }
  }

  function unwrap() {
    for (const { console, method, original, proxy, handler } of wrapped) {
      try {
        delete handler.apply;
        if (console[method] === proxy) {
          console[method] = original;
        }
      } catch {
        // Locked meanwhile: without its trap it passes everything on.
      }
    }
    wrapped = [];
  }

  // What a page dispatches itself is none of the engine's word, and could switch this off.
  const trusted = listener => event => event.isTrusted && listener(event);
  const onError = trusted(event => {
    // An image or script that failed to load is told by its request.
    if (event.target instanceof Node) {
      return;
    }
    const at = event.filename ? `${event.filename}:${event.lineno}:${event.colno}` : "";
    const { error } = event;
    add("error", () => FetchDescribe.all(["Uncaught", error ?? event.message]), { from: at });
  });
  const onRejection = trusted(event =>
    add("error", () => FetchDescribe.all(["Uncaught (in promise)", event.reason]), { from: "" }),
  );
  const onViolation = trusted(event =>
    add(
      event.disposition === "report" ? "warning" : "error",
      () => [
        FetchDescribe.one(`Content Security Policy (${event.effectiveDirective}) blocked ${event.blockedURI || "inline"}`),
      ],
      { from: event.sourceFile ? `${event.sourceFile}:${event.lineNumber}:${event.columnNumber}` : "" },
    ),
  );
  // A page kept for Back may be shown again long after, when nothing could still take the traps out.
  const onHide = trusted(() => {
    flush();
    stop();
  });
  const onShow = trusted(event => event.persisted && start("back"));

  function listen(isListening) {
    const change = isListening ? "addEventListener" : "removeEventListener";
    window[change]("error", onError, true);
    window[change]("unhandledrejection", onRejection, true);
    window[change]("securitypolicyviolation", onViolation, true);
    window[change]("pagehide", onHide, true);
  }

  /** `kind`: a "new" document, one come "back" from the history, or one that was "open" before the tab was inspected. */
  function start(kind) {
    if (port) {
      return;
    }
    let opened;
    try {
      opened = browser.runtime.connect({ name: kind });
    } catch {
      // The extension is on its way out.
      return;
    }
    port = opened;
    wrap();
    listen(true);
    window.addEventListener("pageshow", onShow, true);
    opened.onDisconnect.addListener(() => port === opened && stop());
    opened.onMessage.addListener(message => {
      if (port !== opened) {
        return;
      }
      if (message.type === "inspected") {
        isInspected = true;
        flush();
      } else if (message.type === "evaluate") {
        plant(message.name);
        opened.postMessage({ planted: message.name });
      } else {
        stop();
      }
    });
  }

  function stop() {
    unwrap();
    listen(false);
    timer = clearTimeout(timer) || 0;
    isInspected = false;
    entries = [];
    dropped = 0;
    const closed = port;
    port = null;
    closed?.disconnect();
  }

  /**
   * Puts a function called `name`, which no page can guess, on the window for the user's code to be
   * handed to (background.js). It is gone before that code runs.
   */
  function plant(name) {
    const answering = port;
    const answer = (isError, value) =>
      answering.postMessage({ evaluated: name, isError, value: FetchDescribe.one(value) });
    const run = (code, isAsync) => {
      delete page[name];
      let value;
      try {
        value = code();
      } catch (error) {
        answer(true, error);
        return;
      }
      if (isAsync === true) {
        Promise.resolve(value).then(
          // In a list, so that a promise in it is shown and not waited for.
          result => answer(false, own(result)[0]),
          error => answer(true, error),
        );
      } else {
        answer(false, value);
      }
    };
    Object.defineProperty(page, name, { value: exportFunction(run, window), configurable: true, enumerable: false });
  }

  globalThis.fetchDevConsole = { start };
  start(globalThis.fetchDevConsoleIsLate ? "open" : "new");
})();
