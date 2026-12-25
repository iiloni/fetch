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
- It closes every request it is given, saved or not, and pushes progress into its `items`.
- Regular downloads are kept in `DownloadRepository`. Private ones are in memory until private browsing ends, which stops those still
  arriving.
- On launch it settles what the last run left unfinished. It still follows the downloads that earlier versions handed to Android's
  `DownloadManager` (`SystemDownloadManager`): on launch, and while `DownloadsSheet` is shown and one is unfinished.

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
