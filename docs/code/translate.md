# Page translation: where the code is

[The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Page translation". Decisions: ADR 0001 ("Pages are translated by Gecko's own translator") and 0010 (Google Translate).

## In the engine adapter

- `EngineSession.translation` is a `PageTranslation`: the page's language, the stage, the two languages and why the last try failed. `translate` and `showOriginal` change it.
- `BrowserEngine.translator` is the `PageTranslator`: the languages there are, what a pair still has to download, and what is downloaded, to delete it. It fails with a
  `TranslationException`, whose `TranslationProblem` the app has words for.
- `GeckoTranslator` is the only one, over GeckoView's `TranslationsController.RuntimeTranslation`. `downloadedLanguages` works out what each language really takes, which GeckoView does not say.
- `TranslationTracker` turns what GeckoView tells of a session into that state. Start there if a translation seems stuck or stale: it has the cases where Gecko answers without having done
  anything, fails without saying why, or loads the page again first.
- `PageTranslation.certainLanguage` is what an offer goes by. The tracker tells it from a guess of Gecko's by the order in which they come.
- `RecentTargets` puts back the preference in which Gecko notes the last languages, after a private page's.
- `closestLanguage` and `isSameLanguage` match how pages, the device and the translator write a language.

## In the app

- `BarAction.Translate` opens `LibrarySheet.Translate` and knows nothing else of how a page is translated. `LibrarySheetHost` shows it for a `TranslatablePage`, and closes it when the tab has none.
- `ui/translate/TranslateSheet.kt` has the sheet, its lists of languages, and `TranslationFailureNotice`, which tells of a failure once the sheet is closed.
- `TranslateSheet` shows `DeviceTranslateSheet` or `GoogleTranslateSheet`, by the setting (`TranslationService`), the page and what the user chose for it. Whatever opens
  `LibrarySheet.Translate` gets the user's choice with it.
- `rememberConnection` (`ui/translate`) follows the device's network, for the word about data and because a translated page must not be loaded again offline.
- `ui/translate/TranslationPage.kt` is Settings' list of downloaded languages, and `TranslationServiceHost`, above it, the choice of what translates. `TranslationOfferPage.kt`, below it, is about offers.

## The offer

- `rememberTranslationOffer` (`ui/translate/TranslationOffer.kt`) decides whether there is one and when it is the icon alone (`isSmall`). That time only runs while the pill is in sight and its menu closed.
- `TranslationOffers` (`browser`) has the sites that were asked about and those it was sent away on, in memory, and what was chosen in private tabs. `TranslationOfferSettings` (`:core:data`) has the rest, in DataStore.
- `rememberTranslatedPage`, in the same file, has the pill stay as the way back while a page is shown translated, on the device or as Google's copy.
- `TranslationOfferPill` (`ui/bar`) draws it, and `BrowserBar` gives it its row ([bar.md](bar.md)).
- A tap runs the menu entry's own action and marks the sheet's page as `isTakenUp`, with which `TranslateSheet` starts by itself if there is nothing to download.
- With Google chosen the tap only opens its sheet. Google's copies are never offered, as they keep the original's `lang`, and the original's site counts as asked about once Google has been used for it.

## Google's copies

- `GoogleTranslate` (`browser`) has everything about Google's addresses: `addressFor` a page, `originalOf` a copy, the language of one, Google's languages and what to warn of (`cautions`). Whether
  a page is a copy is a question to its address alone (`originalOf`). Start there if Google changes something.
- `BrowserController.translateWithGoogle` opens a copy, and `showOriginalOfGoogle` leads back: a step back while `LiveTab.googleCopy` says that the page is right before it, and otherwise a link.
  `followGoogleCopy` brings the page back if Google can't be reached.
- `isLocalHost` (`:core:engine`) says which addresses are the user's own network.

## Tests

`TranslationTrackerTest`, `GeckoTranslatorTest` and `PageTranslationTest` in `:core:engine`, `GoogleTranslateTest`, `TranslateScreenTest` and `TranslationOfferScreenTest` in the app. Google's site itself is only tried by hand. `TranslateTest` has the real engine, offline, so only what it says
then: a translation needs the network the first time, and Gecko's own mocks work only in Mozilla's automation and only for the lists.
