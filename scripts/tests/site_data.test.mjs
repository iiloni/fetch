// The site data helper's script, run as it ships against a stand-in for Gecko's `browser`.
// test_site_data.py runs this with `node --test`.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";

const SCRIPT = readFileSync(
  new URL("../../core/engine/src/main/assets/extensions/sitedata/background.js", import.meta.url),
  "utf8",
);
const plain = value => JSON.parse(JSON.stringify(value));

// Gecko's own list knows co.uk; this one only needs to.
function getDomain(host, options) {
  if (host.includes("*")) {
    throw new Error("Invalid hostname");
  }
  if (/^[\d.]+$/.test(host)) {
    return options.allowIPAddress ? host : null;
  }
  return host.split(".").slice(host.endsWith(".co.uk") ? -3 : -2).join(".");
}

function start(getAll) {
  const replies = [];
  let listener;
  const asked = [];
  const browser = {
    publicSuffix: { getDomain },
    cookies: {
      getAll: async details => {
        asked.push(plain(details));
        return getAll();
      },
    },
    runtime: {
      connectNative: app => {
        assert.equal(app, "org.iloni.fetch.sitedata");
        return {
          onMessage: { addListener: added => (listener = added) },
          postMessage: message => replies.push(plain(message)),
        };
      },
    },
  };
  vm.runInContext(SCRIPT, vm.createContext({ browser, URL }));
  return {
    asked,
    replies,
    ask: async request => {
      await listener(request);
      return replies.at(-1);
    },
  };
}

const cookie = (domain, page) => ({
  domain,
  name: "session",
  value: "secret",
  partitionKey: page ? { topLevelSite: page } : null,
});
const JAR = [
  cookie("www.shop.co.uk"),
  cookie(".shop.co.uk"),
  cookie("10.0.0.1"),
  cookie("localhost"),
  cookie("ads.example", "https://news.example"),
];
const counts = reply => Object.fromEntries(reply.sites.map(({ site, cookies }) => [site, cookies]));

test("cookies are counted for the site that clearing would clear", async () => {
  const helper = start(() => JAR);
  const reply = await helper.ask({ id: 7, hosts: ["m.visited.example", "www.shop.co.uk"], all: true });
  assert.equal(reply.id, 7);
  assert.deepEqual(counts(reply), {
    "visited.example": 0,
    "shop.co.uk": 2,
    "10.0.0.1": 1,
    localhost: 1,
    // The embedded site's cookie, under the page's: the user never visited ads.example.
    "news.example": 1,
  });
});

test("one site is answered alone, with or without cookies", async () => {
  const helper = start(() => JAR);
  assert.deepEqual(counts(await helper.ask({ id: 1, hosts: ["shop.co.uk"], all: false })), { "shop.co.uk": 2 });
  assert.deepEqual(counts(await helper.ask({ id: 2, hosts: ["none.example"], all: false })), { "none.example": 0 });
});

test("only regular browsing's cookies are read, partitioned ones too", async () => {
  const helper = start(() => []);
  await helper.ask({ id: 1, hosts: [], all: true });
  assert.deepEqual(helper.asked, [{ storeId: "firefox-default", firstPartyDomain: null, partitionKey: {} }]);
});

test("nothing of a cookie but its site leaves the helper", async () => {
  const helper = start(() => JAR);
  await helper.ask({ id: 1, hosts: [], all: true });
  assert.doesNotMatch(JSON.stringify(helper.replies), /secret|session/);
});

test("a host that is none is left out, and a failure is told", async () => {
  const helper = start(() => []);
  assert.deepEqual((await helper.ask({ id: 1, hosts: ["*"], all: false })).sites, []);
  const failing = start(() => {
    throw new Error("no cookies");
  });
  assert.deepEqual(await failing.ask({ id: 3, hosts: [], all: true }), { id: 3, error: "Error: no cookies" });
});
