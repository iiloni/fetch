"use strict";

// Takes all but the video out of sight in the frame that asks, for as long as Fetch's controls are over it: a site's own
// would show through them, and a paused player keeps its own up. It is the user's style sheet, which a page's own rules
// and policy have no say in and which also counts in its shadow trees. Only a tab's extension API can add one.
// It keeps nothing.
//
// What has the whole screen stays in sight for its background. Within the page, subtitles that the site draws itself go
// too, for those few seconds, as nothing tells them from its controls.
//
// Bump the manifest's version with any change in this directory, or installed copies stay.
const CSS = `
  *:not(:fullscreen, [data-fetch-video]) { visibility: hidden !important; }
  [data-fetch-video] { visibility: visible !important; }
`;

browser.runtime.onMessage.addListener(({ covered }, { tab, frameId }) => {
  const sheet = { code: CSS, cssOrigin: "user", frameId, matchAboutBlank: true, runAt: "document_start" };
  return covered ? browser.tabs.insertCSS(tab.id, sheet) : browser.tabs.removeCSS(tab.id, sheet);
});
