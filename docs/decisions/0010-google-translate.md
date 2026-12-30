# 0010: Google Translate as a choice

Status: accepted (2026-12-30)

## Context

Pages are translated on the device ([0001](0001-engine-geckoview.md)). That keeps them private, but it has far fewer languages than Google, downloads each one and is
slower on long pages. The owner decided that users may choose between the two in Settings, that the device stays the default, and that
Google is reached by the way that is free.

## Decisions

**Google's own site for translated pages.** `https://translate.google.com/translate?sl=auto&tl=<language>&u=<address>` redirects to a copy of the page on `translate.goog`, which
Google loads and translates itself. It costs nothing and needs no key. Google documents how to read the address of such a copy, for ad networks, but not the way in, which may
change without notice. So all that Fetch knows of either is in one place, `GoogleTranslate`. What was weighed against it:

- **Google's paid API** needs a key. One of Fetch's own would be in an open-source app for anyone to take, with the owner paying, and one of the user's asks them for an account with a card.
- **The endpoints that other apps call for free** are not meant for them. Google can block them at any time, and using them goes against its terms.

**It is a page like any other, not a state of the page.** The tab goes on to the copy, so Back leads to the original. The address bar, sharing, bookmarks, history, site
settings and a tab opened again all have the copy's address, because that is the site the page came from: showing the original's would say that a page is from
its site when Google wrote it. **Show original** reads the original's address out of the copy's, so it also works after a link in the copy, in a tab opened again and for a copy
that Fetch did not ask for. If the original is right before the copy in the tab's history, it is a step back, which keeps the page's sign-in and place. Otherwise the
address is only what a page says, so it loads as a link does, never as the user's own.

**The user knows before anything is sent.** The sheet says that Google gets the address, each time. In a private tab, and for an address on the user's own network (`isLocalHost`), it
also says so in particular, and puts the device's translator first. A public name that leads to a private address is not caught.

**Not all of an address is sent.** A user name and password in it are left out. The part after the `#` never leaves the phone in a request: Fetch puts it on its own
request's address instead of the page's, and the engine carries it over the redirect to the copy. There the copy's
scripts can read it, Google's among them, so this is less to send but no secret.

**The last languages are the engine's to remember,** for both ways of translating. Fetch adds Google's to Gecko's own list (`PageTranslator.noteTarget`), but none from a private tab.

## Consequences

- Google sees the address, the time and the user's network address, and its cookies in that browsing mode. Links followed in a copy go through Google too.
- Pages behind a sign-in, and on the user's own network, can't be translated so. Some interactive pages break.
- Google at times asks whether the user is a robot, as when many requests come from their network. That is a page like any other to answer, with the same ways back.
- If Google changes or closes the site, its own page says so, and Back leads to the original. A request that gets no answer leaves the tab empty, as every failed load does, with the original gone but still
  the place the engine's history is at. Back would then pass over it, so Fetch loads it again.
