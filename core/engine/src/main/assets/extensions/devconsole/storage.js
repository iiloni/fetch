"use strict";

// What the inspected page keeps on the device: its cookies, and its local and session storage. Looked at and changed
// only when the user asks for it (background.js), and never remembered here.
//
// Every request names a document, the one the user is looking at, and is for that one alone. What is shown of cookies
// is what can be changed: those of the page's own host or a domain above it, in the tab's own store, and either not
// partitioned or in the partition of the page's own site. The same host's cookies inside other sites are theirs.
const FetchStorage = (() => {
  const STORES = { "firefox-default": false, "firefox-private": true };
  const MAX_ENTRIES = 500;
  /** Of an item in a list; all of it is read as it is opened. A cookie has at most 4 KB, which always come. */
  const MAX_LISTED = 1024;
  const MAX_NAME = 1024;
  const MAX_VALUE = 64 * 1024;
  /** A page too busy to make a change by then must not make it later, when nobody expects it. */
  const LATEST_MS = 8000;

  /** The registrable domain. Addresses and names without a public suffix (localhost, nas.lan) are sites of their own. */
  function siteOf(host) {
    const options = { allowIPAddress: true, allowPlainSuffix: true, allowUnknownSuffix: true };
    try {
      return browser.publicSuffix.getDomain(host, options) || host;
    } catch {
      return host;
    }
  }

  const isAddress = host => host.startsWith("[") || /^\d+(\.\d+){3}$/.test(host);
  const bare = domain => domain.replace(/^\./, "");
  const isUnder = (host, domain) => host === domain || host.endsWith(`.${domain}`);

  /** Whether a page at `host` can have a cookie of this domain. */
  const reaches = ({ domain, isHostOnly }, host) => (isHostOnly ? domain === host : isUnder(host, domain));

  /** Whether a cookie's partition is that of the page's own site, with the page at the top. */
  function isOwnPartition(key, page) {
    if (!key) {
      return true;
    }
    if (key.hasCrossSiteAncestor) {
      return false;
    }
    try {
      const top = new URL(key.topLevelSite);
      return top.protocol === page.protocol && siteOf(top.hostname) === siteOf(page.hostname) && (!top.port || top.port === page.port);
    } catch {
      return false;
    }
  }

  /** Where the tab's cookies are. Private and regular ones must never be mistaken for each other. */
  function storeOf({ cookieStoreId, incognito }) {
    if (STORES[cookieStoreId] !== incognito) {
      throw new Error("A tab of an unknown store");
    }
    return cookieStoreId;
  }

  /** The page's cookies as the app is told of them, each with the engine's own `key` of its partition. */
  async function cookiesOf({ url, tab }) {
    const page = new URL(url);
    const all = await browser.cookies.getAll({ storeId: storeOf(tab), domain: siteOf(page.hostname), partitionKey: {} });
    return all
      .filter(({ partitionKey }) => isOwnPartition(partitionKey, page))
      .map(cookie => ({
        key: cookie.partitionKey ?? null,
        told: {
          name: cookie.name,
          value: cookie.value,
          domain: bare(cookie.domain),
          isHostOnly: cookie.hostOnly,
          path: cookie.path,
          isSecure: cookie.secure,
          isHttpOnly: cookie.httpOnly,
          sameSite: cookie.sameSite,
          expires: cookie.session ? null : Math.round(cookie.expirationDate * 1000),
          isPartitioned: Boolean(cookie.partitionKey),
        },
      }))
      .filter(({ told }) => reaches(told, page.hostname));
  }

  /** Whether the engine holds the two for one cookie, of which a new one replaces the last. */
  const isSame = (one, other) =>
    ["name", "domain", "isHostOnly", "path", "isPartitioned"].every(part => one[part] === other[part]);

  const setCookie = ({ url, tab }, cookie, key) =>
    browser.cookies.set({
      url: `${new URL(url).protocol}//${cookie.domain}/`,
      storeId: storeOf(tab),
      name: cookie.name,
      value: cookie.value,
      path: cookie.path,
      secure: cookie.isSecure,
      httpOnly: cookie.isHttpOnly,
      sameSite: cookie.sameSite,
      ...(cookie.isHostOnly ? {} : { domain: cookie.domain }),
      ...(cookie.expires === null ? {} : { expirationDate: cookie.expires / 1000 }),
      ...(key ? { partitionKey: key } : {}),
    });

  /**
   * `cookies.remove` goes by address and name, and of several cookies with that name takes whichever comes first. One that
   * has expired takes the place of exactly its own kind, which is how sites delete theirs. Its value and SameSite don't
   * matter then, and must not be what the engine refuses it for.
   */
  const removeCookie = (document, { told, key }) =>
    setCookie(document, { ...told, value: "-", sameSite: "unspecified", expires: 1 }, key);

  /** What a name promises of its cookie. Sites are held to it, but extensions are not. */
  function keepsPromise({ name, isSecure, isHostOnly, path }) {
    const isHost = /^__host-/i.test(name);
    return !(isHost || /^__secure-/i.test(name)) || (isSecure && (!isHost || (isHostOnly && path === "/")));
  }

  function mayBeSet(cookie, page) {
    const isWithinSite = isUnder(cookie.domain, siteOf(page.hostname));
    return (
      reaches(cookie, page.hostname) &&
      isWithinSite &&
      keepsPromise(cookie) &&
      (cookie.isSecure || !cookie.isPartitioned) &&
      (cookie.isHostOnly || !isAddress(cookie.domain)) &&
      (cookie.expires === null || cookie.expires > Date.now()) &&
      // The engine would take these, and servers would read other cookies in them.
      !/[\0-\x1f\x7f;=]/.test(cookie.name) &&
      !/[\0-\x1f\x7f;]/.test(cookie.value) &&
      !/[\0-\x1f\x7f;]/.test(cookie.path)
    );
  }

  async function putCookie(document, cookie, replaced) {
    const page = new URL(document.url);
    const before = await cookiesOf(document);
    const old = replaced && before.find(({ told }) => isSame(told, replaced));
    const there = before.find(({ told }) => isSame(told, cookie));
    if (there && there !== old) {
      return "exists";
    }
    if (!mayBeSet(cookie, page)) {
      return "refused";
    }
    const key = cookie.isPartitioned ? old?.key || { topLevelSite: page.origin, hasCrossSiteAncestor: false } : null;
    await setCookie(document, cookie, key);
    const isKept = (await cookiesOf(document)).some(({ told }) => isSame(told, cookie) && told.value === cookie.value);
    if (!isKept) {
      return "refused";
    }
    // Only once the new one is there, so that nothing is lost when it is not to be had.
    return old && old !== there ? removeCookies(document, ({ told }) => isSame(told, old.told)) : "done";
  }

  async function removeCookies(document, isMeant) {
    const removed = (await cookiesOf(document)).filter(isMeant);
    await Promise.allSettled(removed.map(cookie => removeCookie(document, cookie)));
    return (await cookiesOf(document)).some(isMeant) ? "refused" : "done";
  }

  function changeCookies(document, { change, entry, replaced }) {
    switch (change) {
      case "put":
        return putCookie(document, entry, replaced);
      case "delete":
        return removeCookies(document, ({ told }) => isSame(told, entry));
      case "clear":
        return removeCookies(document, () => true);
    }
  }

  /** Runs in the document, apart from the page's own scripts, which cannot see or change what it uses. */
  function inDocument({ area, action, change, entry, replaced, name, latest, limits }) {
    if (latest && Date.now() > latest) {
      return { outcome: "late" };
    }
    let store;
    try {
      store = area === "local" ? window.localStorage : window.sessionStorage;
    } catch {
      // The site may not store anything, or the document is sandboxed.
    }
    if (!store) {
      return { isBlocked: true };
    }
    // Called this way, as an item can have the name of a method.
    const { getItem, setItem, removeItem, key, clear } = Storage.prototype;
    const get = item => getItem.call(store, item);
    if (action === "list") {
      const names = [];
      for (let index = 0; ; index++) {
        const item = key.call(store, index);
        if (item === null) {
          break;
        }
        names.push(item);
      }
      const shown = names.filter(item => item.length <= limits.name).sort().slice(0, limits.entries);
      const entries = shown.map(item => {
        const value = get(item) ?? "";
        return { name: item, value: value.slice(0, limits.listed), isCut: value.length > limits.listed };
      });
      return { entries, omitted: names.length - entries.length };
    }
    if (action === "value") {
      const value = get(name);
      return value === null ? {} : { text: value.slice(0, limits.value), isCut: value.length > limits.value };
    }
    if (change === "clear") {
      clear.call(store);
    } else if (change === "delete") {
      removeItem.call(store, entry.name);
    } else {
      if (entry.name !== replaced?.name && get(entry.name) !== null) {
        return { outcome: "exists" };
      }
      try {
        setItem.call(store, entry.name, entry.value);
      } catch {
        return { outcome: "full" };
      }
      if (replaced && replaced.name !== entry.name) {
        removeItem.call(store, replaced.name);
      }
    }
    return { outcome: "done" };
  }

  async function askDocument({ tab, documentId }, asked) {
    const [ran] = await browser.scripting.executeScript({
      target: { tabId: tab.id, documentIds: [documentId] },
      injectImmediately: true,
      func: inDocument,
      args: [{ ...asked, limits: { name: MAX_NAME, listed: MAX_LISTED, entries: MAX_ENTRIES, value: MAX_VALUE } }],
    });
    return ran?.result ?? null;
  }

  /** The `document`'s `area`: "cookies", "local" or "session". Null when the document could not be asked. */
  async function list(document, area) {
    const { hostname } = new URL(document.url);
    const about = { document: document.documentId, host: hostname };
    if (area !== "cookies") {
      const listed = await askDocument(document, { area, action: "list" });
      return listed && { ...about, ...listed };
    }
    const cookies = (await cookiesOf(document)).map(({ told }) => told);
    const order = ({ name, domain, path }) => [name, domain, path].join("\0");
    cookies.sort((one, other) => (order(one) < order(other) ? -1 : 1));
    return { ...about, entries: cookies.slice(0, MAX_ENTRIES), omitted: Math.max(cookies.length - MAX_ENTRIES, 0) };
  }

  /** All of an item's value, as far as it is not too long. */
  const value = (document, area, name) => askDocument(document, { area, action: "value", name });

  /** Makes one change, and says how it went: "done", "exists", "refused", "full" or "late". */
  async function change(document, area, { change, entry, replaced }) {
    const asked = { change, entry, replaced };
    if (area === "cookies") {
      return { outcome: await changeCookies(document, asked).catch(() => "refused") };
    }
    const made = await askDocument(document, { area, action: "change", ...asked, latest: Date.now() + LATEST_MS });
    return made?.isBlocked ? { outcome: "refused" } : made;
  }

  return { list, value, change };
})();
