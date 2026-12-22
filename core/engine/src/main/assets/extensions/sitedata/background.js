"use strict";

// Tells the app which sites have cookies in regular browsing, and how many (SiteDataHelper.kt).
// Only names of sites and counts leave this page: never a cookie's name or value. It changes
// nothing, as clearing is GeckoView's, and private browsing's cookies are never read.
//
// Bump the manifest's version with any change in this directory, or installed copies stay.
const APP = "org.iloni.fetch.sitedata";
const REGULAR = "firefox-default";

// The registrable domain, as GeckoView's clearDataFromBaseDomain takes it. Addresses and names
// without a public suffix (localhost, nas.lan) are sites of their own.
function siteOf(host) {
  const options = { allowIPAddress: true, allowPlainSuffix: true, allowUnknownSuffix: true };
  try {
    return browser.publicSuffix.getDomain(host, options);
  } catch {
    return null;
  }
}

// An embedded site's cookie kept for one page's site alone belongs to that site here: clearing
// it takes the cookie along, and the user never visited the embedded one.
function ownerOf(cookie) {
  const page = cookie.partitionKey?.topLevelSite;
  return siteOf(page ? new URL(page).hostname : cookie.domain.replace(/^\./, ""));
}

// The sites of `hosts` and, with `all`, every other one with cookies.
async function sites({ hosts, all }) {
  const counts = new Map();
  for (const host of hosts) {
    const site = siteOf(host);
    if (site) {
      counts.set(site, 0);
    }
  }
  // Without the two filters, only cookies that are not partitioned would come.
  const cookies = await browser.cookies.getAll({ storeId: REGULAR, firstPartyDomain: null, partitionKey: {} });
  for (const cookie of cookies) {
    const site = ownerOf(cookie);
    if (site && (all || counts.has(site))) {
      counts.set(site, (counts.get(site) || 0) + 1);
    }
  }
  return Array.from(counts, ([site, count]) => ({ site, cookies: count }));
}

const port = browser.runtime.connectNative(APP);
port.onMessage.addListener(async request => {
  try {
    port.postMessage({ id: request.id, sites: await sites(request) });
  } catch (error) {
    port.postMessage({ id: request.id, error: String(error) });
  }
});
