# Downloads and media: where the code is

[The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Engine and privacy" (Downloads, Media) and "While something is going on".

## Asking and telling

`DownloadPromptHost` (`ui/downloads`, mounted by `MainActivity`) has:

- a glass "Download file?" dialog before a page's download starts;
- a notice as it starts and ends, on the bar (`DownloadNotices`, a queue that `BrowserScreen` runs while the bar can show it) or else in a toast;
- the notification permission, asked for at the first one.

## Saving

`FetchDownloadManager` (`downloads/`, one in `AppContainer`) streams the body of each confirmed request into the public Downloads folder.

- `DownloadStorage` is where it goes. `MediaStoreDownloads` writes a pending `MediaStore` row under a sanitized file name, published once whole and deleted on
  failure or cancellation. One that ends short of its announced `contentLength` has failed.
- `request` tells whoever asked once the download has started or will not (`onSettled`), for a tab that only led to the file to close ([tabs.md](tabs.md)).
- It closes every request it is given, saved or not, and pushes progress into its `items`.
- Regular downloads are kept in `DownloadRepository`. Private ones are in memory until private browsing ends, which stops those still
  arriving.
- On launch it settles what the last run left unfinished. It still follows the downloads that earlier versions handed to Android's
  `DownloadManager` (`SystemDownloadManager`): on launch, and while `DownloadsSheet` is shown and one is unfinished.

## Deleting, renaming and sharing

- `delete`, `rename` and `files` of `FetchDownloadManager` do what the list asks, and go by the entry as it is by then. A deletion or new name, once begun, ends even if
  the sheet closes.
- Before any of these, and before a file is opened, `MediaStoreDownloads.isThere` checks that the entry's address still leads to its file: a finished one, owned
  by Fetch, with the name it had, or with its size and made when the entry was. Android can give an address to another file when it rebuilds its MediaStore.
- An old download of Android's `DownloadManager` is deleted through that, and cannot be renamed.
- `deleted` and `renamed` tell `DownloadNotifications` to take a file's notification away, or give it the new name.

## Notifications

- `DownloadNotifications` shows one notification with the progress of all downloads being saved and a Cancel, and one for each that finished,
  opening its file, or failed. A tap on the others opens the Downloads sheet through `requestList`. Private downloads are never
  named.
- `DownloadService`, a `dataSync` foreground service, keeps the process running and awake while `FetchDownloadManager.isSaving`.

## Media

- `MediaPlaybackTracker` (`media/`, one in `AppContainer`, shared with the bar's controls) picks the tab whose media counts. Its `pauseAll` runs when the audio
  is lost.
- `MediaSessionBridge` puts that tab into a platform `MediaSession`, a media notification (`MediaActionReceiver` for its buttons) and audio focus. A private tab's media
  shows a generic title.
- `media/PictureInPicture` enters by itself during fullscreen playback, in the video's aspect ratio clamped to Android's limits. Only the
  page shows in the small window, and closing it pauses the media.
  Android 16 may not say that the window is left when that happens while it still shrinks, so `MainActivity` also takes being resumed for it.

## Fetch's own video controls

In `ui/video`. What they get from the page is in [engine.md](engine.md), "Video controls". Decision: ADR 0001.

- `VideoControlsHost`, mounted by `MainActivity` over the browser and Settings, follows the session with the focus: a page that goes fullscreen takes the focus first, in split view and a
  floating window too. It shows nothing unless the engine itself says that the page is fullscreen, and nothing in picture-in-picture or under Settings.
- `VideoControlsState` has whose controls are in use. While they are Fetch's, `TouchLayer` takes every touch, shown or not; otherwise only the button does.
- `VideoPanel` draws them, always in the dark colors, on tinted glass: they lie outside what the browser's glass can blur.
- `enterPictureInPicture` (`media/PictureInPicture.kt`) is their button's. It also takes a video without sound, which does not enter by itself.
