"use strict";

// Names the site a page is on for links.js, which has no way to: the registrable domain, so that
// news.example.co.uk and example.co.uk are one site, and two blogs on one host's subdomains are not.
// It keeps nothing.
//
// Bump the manifest's version with any change in this directory, or installed copies stay.
browser.runtime.onMessage.addListener(({ host }) => {
  const options = { allowIPAddress: true, allowPlainSuffix: true, allowUnknownSuffix: true };
  try {
    return Promise.resolve(browser.publicSuffix.getDomain(host, options));
  } catch {
    return Promise.resolve(null);
  }
});
