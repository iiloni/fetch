# Page translation: where the code is

[The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Page translation". Decision: ADR 0001 ("Pages are translated by Gecko's own translator").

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
- `rememberConnection` (`ui/translate`) follows the device's network, for the word about data and because a translated page must not be loaded again offline.
- `ui/translate/TranslationPage.kt` is Settings' page, and `TranslationOfferPage.kt` its end, about offers.

## The offer

- `rememberTranslationOffer` (`ui/translate/TranslationOffer.kt`) decides whether there is one and keeps its time, which only runs while the pill is in sight and its menu closed.
- `TranslationOffers` (`browser`) has the sites that were asked about, in memory, and what was chosen in private tabs. `TranslationOfferSettings` (`:core:data`) has the rest, in DataStore.
- `TranslationOfferPill` (`ui/bar`) draws it, and `BrowserBar` gives it its row ([bar.md](bar.md)).
- A tap runs the menu entry's own action and marks the sheet's page as `isTakenUp`, with which `TranslateSheet` starts by itself if there is nothing to download.

## Tests

`TranslationTrackerTest`, `GeckoTranslatorTest` and `PageTranslationTest` in `:core:engine`, `TranslateScreenTest` and `TranslationOfferScreenTest` in the app. `TranslateTest` has the real engine, offline, so only what it says
then: a translation needs the network the first time, and Gecko's own mocks work only in Mozilla's automation and only for the lists.
