"use strict";

// Tells the app of the video that has the whole screen, and does to it what the user asks of Fetch's controls
// (VideoControlsHelper.kt). GeckoView's media session knows neither where a video is nor how fast it plays unless
// the page says so, cannot change its speed, and hears nothing of many videos.
//
// It works on the media element alone, as the engine's own controls do. So a player's own buttons follow, and what a site or its
// protection does not let an element do stays undone. All it reads is through the engine's view of the element, which
// the page cannot change. The app treats it as the page's word all the same.
//
// It runs in every frame, as an embedded player is one, but does nothing until something goes fullscreen there. Only
// the frame that has it then speaks up, over a port that closes as fullscreen ends.
//
// Bump the manifest's version with any change in this directory, or installed copies stay.
(() => {
  const APP = "org.iloni.fetch.videocontrols";
  const MARK = "data-fetch-video";
  const FRAMES = "iframe, frame, object, embed";
  const EVENTS = [
    "play", "playing", "pause", "waiting", "seeking", "seeked", "ended", "ratechange", "durationchange", "loadedmetadata",
    "resize", "progress",
  ];
  const TICK_MS = 1000;
  /** Of the window, in one direction: a video any smaller is a part of what has the screen, as in a game. */
  const MIN_SHARE = 0.8;
  /** Some players give a stream without an end a length of years. */
  const LIVE_FROM_S = 1e6;
  /** For a player that takes its video away to put another in its place. */
  const MISSES = 2;

  let port = null;
  let timer = null;
  let video = null;
  let misses = 0;
  let told = "";
  /** The speed the user chose, for as long as this has the screen: another source starts at the page's own again. */
  let speed = null;
  let covered = false;
  /** The video that stays in sight while the rest is out of it. */
  let marked = null;
  let styling = Promise.resolve();

  /** What has the whole screen in this frame, in whatever shadow tree, or null if that is a frame within it. */
  function fullscreenElement() {
    let found = document.fullscreenElement;
    for (let inner = found; inner; inner = inner.openOrClosedShadowRoot?.fullscreenElement) {
      found = inner;
    }
    return found && !found.matches(FRAMES) ? found : null;
  }

  function* videosIn(root) {
    if (root instanceof HTMLVideoElement) {
      yield root;
    }
    yield* root.querySelectorAll("video");
  }

  /** Those in shadow trees too, which takes a look at every element. */
  function* allVideosIn(root) {
    yield* videosIn(root);
    const hosts = root instanceof Element ? [root, ...root.querySelectorAll("*")] : root.querySelectorAll("*");
    for (const host of hosts) {
      const shadow = host.openOrClosedShadowRoot;
      if (shadow) {
        yield* allVideosIn(shadow);
      }
    }
  }

  /** How large it is to the eye, or 0 for one that is no more than a part of what has the screen. */
  function sizeOf(candidate) {
    const { left, top, right, bottom } = candidate.getBoundingClientRect();
    const width = Math.min(right, window.innerWidth) - Math.max(left, 0);
    const height = Math.min(bottom, window.innerHeight) - Math.max(top, 0);
    if (width <= 0 || height <= 0 || Math.max(width / window.innerWidth, height / window.innerHeight) < MIN_SHARE) {
      return 0;
    }
    return width * height;
  }

  /** The video to control: the largest, and of several on top of each other, such as an ad over what it comes before, the one that plays. */
  function findVideo() {
    const root = fullscreenElement();
    if (!root) {
      return null;
    }
    const pick = videos => {
      let best = null;
      let bestRank = [];
      for (const candidate of videos) {
        // Of one between two sources nothing is known either, but it is still the same.
        const isKnown = candidate.readyState > 0 || candidate === root || candidate === video;
        const size = isKnown ? sizeOf(candidate) : 0;
        // The one it is already, before one that is no better.
        const rank = [Math.round(size / 1000), candidate.paused ? 0 : 1, candidate === video ? 1 : 0];
        if (size > 0 && (!best || isHigher(rank, bestRank))) {
          best = candidate;
          bestRank = rank;
        }
      }
      return best;
    };
    return pick(videosIn(root)) ?? pick(allVideosIn(root));
  }

  function isHigher(rank, than) {
    const at = rank.findIndex((value, index) => value !== than[index]);
    return at >= 0 && rank[at] > than[at];
  }

  function describe() {
    const { duration, seekable, currentTime, playbackRate, paused, seeking, readyState, videoWidth, videoHeight } = video;
    const isLive = !(duration < LIVE_FROM_S) && !Number.isNaN(duration);
    const last = seekable.length - 1;
    return {
      position: currentTime,
      duration: isLive || Number.isNaN(duration) ? 0 : duration,
      isLive,
      seekStart: last < 0 ? 0 : seekable.start(0),
      seekEnd: last < 0 ? 0 : seekable.end(last),
      speed: playbackRate,
      isPlaying: !paused,
      isWaiting: seeking || readyState < HTMLMediaElement.HAVE_FUTURE_DATA,
      width: videoWidth,
      height: videoHeight,
    };
  }

  function tell(message) {
    const text = JSON.stringify(message);
    if (port && text !== told) {
      told = text;
      port.postMessage(message);
    }
  }

  function follow(next) {
    if (next === video) {
      return;
    }
    if (video) {
      EVENTS.forEach(type => video.removeEventListener(type, onChange));
    }
    video = next;
    if (video) {
      EVENTS.forEach(type => video.addEventListener(type, onChange));
      if (speed !== null) {
        video.playbackRate = speed;
      }
    }
    if (!video) {
      // The app has taken its controls away, and has nobody left to say so to.
      setCovered(false);
    } else if (covered) {
      mark(video);
    }
  }

  function onChange(event) {
    if (!event.isTrusted || event.target !== video) {
      return;
    }
    if (event.type === "loadedmetadata" && speed !== null) {
      video.playbackRate = speed;
    }
    look();
  }

  function onTick() {
    misses++;
    look();
  }

  function look() {
    const found = findVideo();
    if (found) {
      misses = 0;
      follow(found);
    } else if (misses >= MISSES) {
      follow(null);
    }
    tell(video ? { video: describe() } : { video: null });
  }

  function mark(next) {
    if (next !== marked) {
      marked?.removeAttribute(MARK);
      next?.setAttribute(MARK, "");
      marked = next;
    }
  }

  /** One after the other, as the last of two that cross would stay. The mark goes last, or the video would flicker. */
  function setCovered(next) {
    if (next === covered) {
      return;
    }
    covered = next;
    if (covered) {
      mark(video);
    }
    styling = styling
      .then(() => browser.runtime.sendMessage({ covered: next }))
      .catch(() => {})
      .then(() => {
        if (!covered) {
          mark(null);
        }
      });
  }

  function seekTo(position) {
    const last = video.seekable.length - 1;
    if (last >= 0 && Number.isFinite(position)) {
      video.currentTime = Math.min(Math.max(position, video.seekable.start(0)), video.seekable.end(last));
    }
  }

  function onCommand({ type, value }) {
    if (type === "cover") {
      setCovered(value === true);
      return;
    }
    if (!video) {
      return;
    }
    switch (type) {
      case "play":
        video.play().catch(() => look());
        break;
      case "pause":
        video.pause();
        break;
      case "seek":
        seekTo(value);
        break;
      case "skip":
        seekTo(video.currentTime + value);
        break;
      case "speed":
        speed = value;
        video.playbackRate = value;
        break;
    }
    look();
  }

  function start() {
    if (port) {
      return;
    }
    const connected = browser.runtime.connectNative(APP);
    port = connected;
    told = "";
    misses = 0;
    connected.onMessage.addListener(onCommand);
    connected.onDisconnect.addListener(() => {
      if (port === connected) {
        port = null;
        stop();
      }
    });
    timer = setInterval(onTick, TICK_MS);
  }

  function stop() {
    clearInterval(timer);
    setCovered(false);
    follow(null);
    speed = null;
    port?.disconnect();
    port = null;
  }

  function onFullscreen() {
    if (!fullscreenElement()) {
      stop();
      return;
    }
    try {
      start();
      look();
    } catch {
      // The extension is gone, or the app listens no more: the page's own controls are all there is.
      stop();
    }
  }

  document.addEventListener("fullscreenchange", onFullscreen);
  // Going away, a page takes its video with it; one kept for Back is out of fullscreen by then.
  window.addEventListener("pagehide", stop);
  // For one that had the screen before this came, as Fetch's controls were turned on.
  onFullscreen();
})();
