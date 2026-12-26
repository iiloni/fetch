"use strict";

// Shows the app what goes on in the one tab the user inspects (DevConsoleHelper.kt), runs what they
// type there, and reads and changes what its page has stored. Without such a tab nothing is registered, and no
// page or request comes by here.
//
// The app is the only one that is listened to: its port is the way in for everything asked, and out for
// everything seen. Documents (page.js) tell what they logged over ports of their own, and are told no
// more than whether to. There is no way in for other extensions, or for pages.
//
// Gecko lets a background page of this kind stop when idle, but not while that port is open, which it is
// for as long as the extension is installed. If the process ends, the app installs it anew.
//
// Bump the manifest's version with any change in this directory, or installed copies stay.
const APP = "org.iloni.fetch.devconsole";
const PAGES = ["http://*/*", "https://*/*"];
const SCRIPTS = ["describe.js", "page.js"];
const FLUSH_MS = 50;
/** How long to wait for what normally takes no time: pages letting go, and tabs saying whose they are. */
const PATIENCE_MS = 1000;
/** After how long to look for the tab again, twice as long each time up to the last. */
const FIRST_RETRY_MS = 250;
const LAST_RETRY_MS = 4000;
/** What the engine says of a script whose value cannot leave the page. */
const UNCOPIED = /non-structured-clonable/;
/** At most this many of each go to the app at a time. */
const MAX_BATCH = 100;

const app = browser.runtime.connectNative(APP);
/** The ports of the inspected tab's documents, each with what resolves once it has closed. */
const documents = new Map();
let inspected = null;
let work = Promise.resolve();

/** One tab being inspected, from the app's `attach` to its `detach`. */
class Inspection {
  constructor(id) {
    this.id = id;
    this.tabId = null;
    this.network = null;
    this.isOver = false;
    this.entries = [];
    this.dropped = 0;
    this.requests = new Map();
    this.timer = 0;
    this.retry = 0;
    this.retryAfter = FIRST_RETRY_MS;
    this.answers = new Map();
    /** Resolves once the page is there to be asked. */
    this.arrived = Promise.withResolvers();
  }

  tell(message) {
    if (!this.isOver) {
      app.postMessage({ ...message, id: this.id });
    }
  }

  async start() {
    clearTimeout(this.retry);
    const tabId = await tabOfApp();
    if (this.isOver) {
      return;
    }
    if (tabId === null) {
      this.startLater();
      return;
    }
    this.tabId = tabId;
    this.retryAfter = FIRST_RETRY_MS;
    this.network = new FetchNetwork(tabId, request => this.onRequest(request));
    await inTime(
      browser.scripting.registerContentScripts([
        {
          id: "page",
          js: SCRIPTS,
          matches: PAGES,
          allFrames: true,
          matchOriginAsFallback: true,
          runAt: "document_start",
          persistAcrossSessions: false,
        },
      ]),
    );
    const into = { target: { tabId, allFrames: true }, injectImmediately: true };
    // Without a web page yet this fails, and the next one starts with the scripts.
    await inTime(
      browser.scripting
        .executeScript({ ...into, func: () => (globalThis.fetchDevConsoleIsLate = true) })
        .then(() => browser.scripting.executeScript({ ...into, files: SCRIPTS })),
    );
    this.tell({ type: "attached" });
  }

  /** The app is told nothing until there is a tab, and a busy one may only have been slow to say that it is the one. */
  startLater() {
    this.retry = setTimeout(
      () =>
        next(async () => {
          if (inspected === this && this.tabId === null) {
            await this.start();
          }
        }),
      this.retryAfter,
    );
    this.retryAfter = Math.min(this.retryAfter * 2, LAST_RETRY_MS);
  }

  async stop() {
    clearTimeout(this.retry);
    this.network?.close();
    this.network = null;
    this.tabId = null;
    this.timer = clearTimeout(this.timer) || 0;
    this.entries = [];
    this.requests.clear();
    this.arrived = Promise.withResolvers();
    const unregistered = browser.scripting.unregisterContentScripts();
    for (const port of documents.keys()) {
      port.postMessage({ type: "stop" });
    }
    // Each closes its port once the page has its own console back, which must come before the extension goes.
    await inTime(Promise.all([unregistered, ...documents.values()]));
    documents.clear();
  }

  onDocument(port) {
    port.postMessage({ type: "inspected" });
    if (port.sender.frameId === 0) {
      this.arrived.resolve();
    }
    if (port.sender.frameId === 0 && port.name !== "open") {
      this.flush();
      const request = port.name === "new" ? this.network.takeDocument() : null;
      this.tell({ type: "navigated", url: port.sender.url, request });
    }
  }

  onEntries(sender, { entries, dropped }) {
    const frame = sender.frameId === 0 ? null : sender.origin || sender.url;
    for (const entry of Array.isArray(entries) ? entries : []) {
      if (this.entries.length < MAX_BATCH) {
        this.entries.push({ ...entry, frame });
      } else {
        this.dropped++;
      }
    }
    this.dropped += Number(dropped) || 0;
    this.flushSoon();
  }

  onRequest(request) {
    // Last in line again, and as it is by then.
    this.requests.delete(request.id);
    this.requests.set(request.id, request);
    this.flushSoon();
  }

  flushSoon() {
    this.timer ||= setTimeout(() => this.flush(), FLUSH_MS);
  }

  flush() {
    this.timer = clearTimeout(this.timer) || 0;
    if (this.entries.length || this.dropped) {
      this.tell({ type: "console", entries: this.entries, dropped: this.dropped });
      this.entries = [];
      this.dropped = 0;
    }
    if (this.requests.size) {
      const all = Array.from(this.requests.values());
      this.requests.clear();
      for (let from = 0; from < all.length; from += MAX_BATCH) {
        this.tell({ type: "network", requests: all.slice(from, from + MAX_BATCH) });
      }
    }
  }

  /**
   * Runs what the user typed in the page's own world, where the page's policy has no say. As an expression
   * first, which page.js gets to look at where it is; what is none, such as `let x = 1`, runs
   * as a script, whose value comes back as a copy. Never in another document than the one it was typed for, and only
   * code that could not even begin is tried again: what it does must not be done twice.
   */
  async evaluate(code) {
    const port = Array.from(documents.keys()).find(({ sender }) => sender.tab.id === this.tabId && sender.frameId === 0);
    if (!port) {
      return null;
    }
    // These would be an expression too, and then define nothing.
    if (!/^\s*(?:async\s+)?(?:function|class)\b/.test(code)) {
      const name = `fetch${crypto.randomUUID().replaceAll("-", "")}`;
      const planted = Promise.withResolvers();
      const evaluated = Promise.withResolvers();
      this.answers.set(name, { port, planted, evaluated });
      try {
        port.postMessage({ type: "evaluate", name });
        await planted.promise;
        // Told to wait only for what the code itself awaits, not for a promise that it comes to.
        const isAsync = /\bawait\b/.test(code);
        const ran = await this.run(
          port,
          isAsync ? `window.${name}(async () => [(\n${code}\n)], true)` : `window.${name}(() => (\n${code}\n), false)`,
        );
        if (!ran) {
          return null;
        }
        // Whatever the code throws is caught there, so this is about its syntax.
        if (!ran.error) {
          return await evaluated.promise;
        }
        if (ran.error.name !== "SyntaxError") {
          return { isError: true, value: FetchDescribe.one(ran.error) };
        }
        await this.run(port, `delete window.${name}`);
      } finally {
        this.answers.delete(name);
      }
    }
    const ran = await this.run(port, code);
    if (!ran || ran.isUncopied) {
      // One that ran has a function or a part of the page as its value, which stays there.
      return ran && { isError: false, value: { kind: "object", text: "Object" } };
    }
    return ran.error
      ? { isError: true, value: FetchDescribe.one(ran.error) }
      : { isError: false, value: FetchDescribe.one(ran.result) };
  }

  onAnswer(port, { planted, evaluated, isError, value }) {
    const waiting = this.answers.get(planted ?? evaluated);
    if (waiting?.port !== port) {
      return;
    }
    if (planted) {
      waiting.planted.resolve();
    } else {
      waiting.evaluated.resolve({ isError, value });
    }
  }

  /** What was asked of a document that is gone has no answer. */
  onGone(port) {
    for (const waiting of this.answers.values()) {
      if (waiting.port === port) {
        waiting.planted.reject();
        waiting.evaluated.resolve(null);
      }
    }
  }

  /** The page's own document, not one in a frame. The last to come, as the one before may still be on its way out. */
  page() {
    const pages = Array.from(documents.keys()).filter(({ sender }) => sender.tab.id === this.tabId && sender.frameId === 0);
    return pages.at(-1)?.sender;
  }

  /**
   * Reads what the page has stored, or changes it (storage.js). Whatever is asked of a `document` is for that one alone:
   * once another has taken its place, nothing is done.
   */
  async storage({ action, area, document, name, change }) {
    if (!document) {
      // Right after attaching, the page may not have said yet that it is there.
      await inTime(this.arrived.promise);
    }
    const page = this.page();
    if (!page || !/^https?:/.test(page.url) || (document && page.documentId !== document)) {
      return document && action === "change" ? { outcome: "gone" } : null;
    }
    switch (action) {
      case "list":
        return FetchStorage.list(page, area);
      case "value":
        return FetchStorage.value(page, area, name);
      case "change":
        return FetchStorage.change(page, area, change);
    }
  }

  /** What the document at `port` made of `code`: a `result` or an `error`. Null when it is gone. */
  async run({ sender }, code) {
    const target = { tabId: sender.tab.id, documentIds: [sender.documentId] };
    try {
      const [ran] = await browser.userScripts.execute({ target, world: "MAIN", injectImmediately: true, js: [{ code }] });
      return ran ?? null;
    } catch (error) {
      return UNCOPIED.test(error?.message) ? { isUncopied: true } : null;
    }
  }
}

/**
 * The tab the app means. Its session is the only one that lets this extension update its tab
 * (DevConsoleHelper.kt), and nothing is changed by it, so no page has to be asked who it is.
 */
async function tabOfApp() {
  const tabs = await browser.tabs.query({});
  const answers = tabs.map(({ id }) => browser.tabs.update(id, { active: false }).then(() => id));
  return Promise.race([Promise.any(answers).catch(() => null), patience()]);
}

const patience = () => new Promise(resolve => setTimeout(resolve, PATIENCE_MS, null));

/** Waits for `step`, whatever comes of it, but not for good: a page that hangs must not hold up the next one. */
const inTime = step => Promise.race([step.catch(() => null), patience()]);

/** One after the other, however fast the app changes its mind. */
const next = step => (work = work.then(step).catch(() => {}));

async function detach() {
  const last = inspected;
  if (last) {
    last.isOver = true;
    inspected = null;
    await last.stop();
  }
}

app.onMessage.addListener(async message => {
  switch (message.type) {
    case "attach":
      next(async () => {
        await detach();
        inspected = new Inspection(message.id);
        await inspected.start();
      });
      break;
    case "detach":
      next(async () => {
        await detach();
        app.postMessage({ type: "detached", id: message.id });
      });
      break;
    case "evaluate": {
      const answer = await inspected?.evaluate(message.code).catch(() => null);
      app.postMessage({ type: "answer", ask: message.ask, answer: answer ?? null });
      break;
    }
    case "storage": {
      // Without a document to hold it to, a change could end up in any.
      const isAimed = message.action !== "change" || message.document;
      const answer = isAimed ? await inspected?.storage(message).catch(() => null) : null;
      app.postMessage({ type: "answer", ask: message.ask, answer: answer ?? null });
      break;
    }
    case "body":
      app.postMessage({ type: "answer", ask: message.ask, answer: inspected?.network?.bodies.get(message.request) ?? null });
      break;
  }
});

browser.runtime.onConnect.addListener(port => {
  const tabId = port.sender.tab?.id;
  if (!inspected || inspected.tabId !== tabId) {
    // Nothing of another tab is even looked at.
    port.postMessage({ type: "stop" });
    return;
  }
  const closed = Promise.withResolvers();
  documents.set(port, closed.promise);
  port.onDisconnect.addListener(() => {
    documents.delete(port);
    closed.resolve();
    inspected?.onGone(port);
  });
  port.onMessage.addListener(message => {
    if (inspected?.tabId !== tabId) {
      return;
    }
    if (message.entries || message.dropped) {
      inspected.onEntries(port.sender, message);
    } else {
      inspected.onAnswer(port, message);
    }
  });
  inspected.onDocument(port);
});

// The engine gives a page whose process ended a new tab, in the same session.
browser.tabs.onRemoved.addListener(tabId => {
  if (inspected?.tabId === tabId) {
    const { id } = inspected;
    inspected.tell({ type: "interrupted" });
    next(async () => {
      if (inspected?.id === id) {
        await inspected.stop();
        await inspected.start();
      }
    });
  }
});
browser.tabs.onCreated.addListener(() => {
  if (inspected) {
    next(async () => {
      if (inspected?.tabId === null) {
        await inspected.start();
      }
    });
  }
});
