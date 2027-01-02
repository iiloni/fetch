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
- `MediaPlaybackService`, a `mediaPlayback` foreground service with that same notification, has Android leave Fetch and its pages' processes running, and give
  them the audio, out of sight. The bridge starts it whenever media plays, and its `hold` says for how long:
  - `Awake` while media plays and for 30 seconds after, with a wake lock, as Gecko's own is gone between two tracks. Media that goes away altogether
    gets those 30 seconds only out of sight (`awaitNextTrack`).
  - `Resting` for the rest of the 10 minutes after a pause, without the lock. Then `None`, which ends it and leaves the notification of paused media.
  - Stop, a swipe on the notification, and Fetch swiped out of the app switcher end it at once (`ended`). Out of sight that page cannot start again by itself.
- Android 12 has no `Resting`, as a service's notification cannot be swiped away there.
- Android refuses that start out of sight unless the user asked for it (the notification, the lock screen, a headset). Android 15 and later then refuse the audio
  too, which pauses the page; before, it plays for as long as Android lets it. The service is tried again as Fetch is back on screen.
- Out of sight, the audio focus is asked for only once the service is up: Android 15 and later refuse it before.
- `media/PictureInPicture` enters by itself during fullscreen playback, in the video's aspect ratio clamped to Android's limits. Only the
  page shows in the small window, and closing it pauses the media.
