# AI: where the code is

[The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "AI". Decisions: ADR 0011.

## The setup

- `AiRepository` (`:core:data`, `ai/`) has the provider in use and an `AiConnection` for each: address, model, whether there is a key and whether the notice was accepted. It never has the key in it.
- `access` is the only way to the key. It reads the key, address and model at once, as an `AiAccess` for one request.
- `DataStoreAiRepository` keeps them in a file of its own (`ai.preferences_pb`). `AesKeyCipher` encrypts the key with one of Android's keystore, for its provider and address. Robolectric has no
  keystore, so tests give it a key and `PageSummaryTest` has the real one.
- `ui/ai/AiSettingsPage.kt` is Settings' page, in an `aiContent` slot, and `AiDialogs.kt` asks for the address, key and model. The key's field is in `remember`, not in state that Android saves.

## Asking a provider

- `AiClient` (`ai/`) is what features use: `ask`, a flow of the answer as it grows, and `models`. A request has instructions and a list of messages by role, so it can carry a conversation. It fails with an `AiException`,
  whose `AiProblem` has its words in `ui/ai/AiTexts.kt`.
- `AiProtocols.kt` has the three formats, each with what it asks, how it reads an event and what its errors mean. Start there if a provider changes something.
- `AiHttp` sends them, and has the limits of size and time, the events of a stream, the refusal of redirects and the check of plain HTTP. Ending the flow ends the connection.
- `AiAddress` reads what the user typed as an address. `isOwnNetworkHost` says where plain HTTP may go.
- Nothing of this is logged but an `AiProblem`, a status and class names of exceptions.

## Summaries

- `EngineSession.extractText` is the page's text (`PageText`), from GeckoView's page extraction (`GeckoPageText.kt`), which is experimental. It gives none for a private session.
- `PageSummaries` (`summary/`) has the open `SummaryCard` and what it is waiting for, and keeps each page's summary until the page goes. `SummaryText.kt` has the instructions, and makes lines of plain text from an answer.
- `summaryMenuItem` (`ui/summary/SummaryMenu.kt`) is the menu's entry, among the `tools` of `menuGroups`. It is not a `BarAction`, so the bar can't have it as a button.
- It opens the card and then `LibrarySheet.Summary`. `LibrarySheetHost` closes the card with the sheet, and the sheet where there is no card, such as after Android has restarted Fetch.

## Tests

`HttpAiClientTest` has every format against `FakeAiServer`, a server in the test, as the providers document them. No test asks a real provider. `AiAddressTest`, `DataStoreAiRepositoryTest`, `PageSummariesTest`, `SummaryTextTest`,
`SummaryScreenTest` and `AiSettingsPageTest` have the rest, and `PageSummaryTest` has what takes a phone: the engine's text, the keystore and plain HTTP.
