// The video controls' scripts, run as they ship against stand-ins for a page and Gecko's `browser`.
// test_video_controls.py runs this with `node --test`.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";

const read = name =>
  readFileSync(new URL(`../../core/engine/src/main/assets/extensions/videocontrols/${name}`, import.meta.url), "utf8");
const plain = value => JSON.parse(JSON.stringify(value));
const settled = async () => {
  for (let turn = 0; turn < 5; turn++) {
    await new Promise(resolve => setImmediate(resolve));
  }
};

/** A frame of 800 by 400 pixels with video.js in it. */
function open() {
  const ticks = [];
  const ports = [];
  const sheets = [];
  const listeners = {};

  class Element {
    constructor(tag, children = []) {
      this.tag = tag;
      this.children = children;
      this.attributes = new Map();
    }
    matches(selector) {
      return selector.split(", ").includes(this.tag);
    }
    *all() {
      for (const child of this.children) {
        yield child;
        yield* child.all();
      }
    }
    querySelectorAll(selector) {
      return [...this.all()].filter(it => selector === "*" || it.tag === selector);
    }
    setAttribute(name, value) {
      this.attributes.set(name, value);
    }
    removeAttribute(name) {
      this.attributes.delete(name);
    }
  }
  class HTMLVideoElement extends Element {
    constructor(state = {}) {
      super("video");
      this.listeners = new Map();
      Object.assign(this, {
        duration: 60, currentTime: 5, playbackRate: 1, paused: false, seeking: false, readyState: 4, videoWidth: 320,
        videoHeight: 180, box: [0, 0, 800, 400], range: [0, 60],
      }, state);
    }
    get seekable() {
      return { length: this.range ? 1 : 0, start: () => this.range[0], end: () => this.range[1] };
    }
    getBoundingClientRect() {
      const [left, top, right, bottom] = this.box;
      return { left, top, right, bottom };
    }
    addEventListener(type, call) {
      this.listeners.set(type, call);
    }
    removeEventListener(type) {
      this.listeners.delete(type);
    }
    fire(type, isTrusted = true) {
      this.listeners.get(type)?.({ type, isTrusted, target: this });
    }
    play() {
      this.paused = false;
      return Promise.resolve();
    }
    pause() {
      this.paused = true;
    }
  }
  const document = { fullscreenElement: null, addEventListener: (type, call) => (listeners[type] = call) };
  const browser = {
    runtime: {
      connectNative(app) {
        assert.equal(app, "org.iloni.fetch.videocontrols");
        const port = {
          sent: [],
          onMessage: { addListener: call => (port.receive = call) },
          onDisconnect: { addListener: call => (port.drop = call) },
          postMessage: message => port.sent.push(plain(message)),
          disconnect: () => (port.isClosed = true),
        };
        ports.push(port);
        return port;
      },
      sendMessage: async message => sheets.push(message.covered),
    },
  };
  const context = {
    browser, document, Element, HTMLVideoElement,
    HTMLMediaElement: { HAVE_FUTURE_DATA: 3 },
    window: { innerWidth: 800, innerHeight: 400, addEventListener: (type, call) => (listeners[type] = call) },
    setInterval: call => ticks.push(call),
    clearInterval: id => delete ticks[id - 1],
  };
  vm.createContext(context);
  vm.runInContext(read("video.js"), context);
  return {
    Element, HTMLVideoElement, ports, sheets, listeners,
    port: () => ports.at(-1),
    last: () => ports.at(-1).sent.at(-1).video,
    enter(element) {
      document.fullscreenElement = element;
      listeners.fullscreenchange();
    },
    tick: () => ticks.forEach(call => call()),
  };
}

const isMarked = video => video.attributes.has("data-fetch-video");

test("nothing is said before something goes fullscreen, and the port closes as that ends", () => {
  const page = open();
  assert.equal(page.ports.length, 0);
  const video = new page.HTMLVideoElement();
  page.enter(video);
  assert.deepEqual(page.last(), {
    position: 5, duration: 60, isLive: false, seekStart: 0, seekEnd: 60, speed: 1, isPlaying: true, isWaiting: false,
    width: 320, height: 180,
  });
  page.enter(null);
  assert.ok(page.port().isClosed);
  assert.equal(video.listeners.size, 0);
});

test("a frame within this one speaks for itself", () => {
  const page = open();
  page.enter(new page.Element("iframe"));
  assert.equal(page.ports.length, 0);
});

test("a video is found in a player, and in its shadow trees", () => {
  const page = open();
  page.enter(new page.Element("div", [new page.Element("span"), new page.HTMLVideoElement({ currentTime: 7 })]));
  assert.equal(page.last().position, 7);

  const other = open();
  const host = new other.Element("player");
  host.openOrClosedShadowRoot = new other.Element("#root", [new other.HTMLVideoElement({ currentTime: 8 })]);
  other.enter(new other.Element("div", [host]));
  assert.equal(other.last().position, 8);
});

test("a small video in something else that is fullscreen has no controls", () => {
  const page = open();
  page.enter(new page.Element("div", [new page.HTMLVideoElement({ box: [0, 0, 200, 100] })]));
  assert.equal(page.last(), null);
});

test("of two on top of each other the one that plays counts", () => {
  const page = open();
  const main = new page.HTMLVideoElement({ paused: true, currentTime: 1 });
  const ad = new page.HTMLVideoElement({ currentTime: 2 });
  page.enter(new page.Element("div", [main, ad]));
  assert.equal(page.last().position, 2);
  ad.paused = true;
  ad.fire("pause");
  assert.equal(page.last().position, 2, "paused, it is still the one");
  main.paused = false;
  page.tick();
  assert.equal(page.last().position, 1);
});

test("a stream without an end is live, however a player says so", () => {
  for (const duration of [Infinity, 2 ** 30]) {
    const page = open();
    page.enter(new page.HTMLVideoElement({ duration, range: null }));
    assert.equal(page.last().isLive, true);
    assert.equal(page.last().duration, 0);
  }
  const page = open();
  page.enter(new page.HTMLVideoElement({ duration: NaN, readyState: 0 }));
  assert.equal(page.last().isLive, false, "not known yet");
});

test("the user's commands reach the video, within what it lets be", () => {
  const page = open();
  const video = new page.HTMLVideoElement();
  page.enter(video);
  const tell = (type, value) => page.port().receive({ type, value });
  tell("pause");
  assert.equal(video.paused, true);
  assert.equal(page.last().isPlaying, false);
  tell("play");
  assert.equal(video.paused, false);
  tell("seek", 30);
  tell("skip", -10);
  assert.equal(video.currentTime, 20);
  tell("skip", -100);
  assert.equal(video.currentTime, 0);
  tell("seek", 1000);
  assert.equal(video.currentTime, 60);
  video.range = null;
  tell("seek", 10);
  assert.equal(video.currentTime, 60, "nothing can be gone to");
});

test("the chosen speed stays for the next source and the next video, until fullscreen ends", () => {
  const page = open();
  const video = new page.HTMLVideoElement();
  const player = new page.Element("div", [video]);
  page.enter(player);
  page.port().receive({ type: "speed", value: 1.5 });
  assert.equal(video.playbackRate, 1.5);
  Object.assign(video, { playbackRate: 1, readyState: 0 });
  video.fire("ratechange");
  assert.notEqual(page.last(), null, "between two sources it is still there");
  video.readyState = 1;
  video.fire("loadedmetadata");
  assert.equal(video.playbackRate, 1.5);
  const next = new page.HTMLVideoElement();
  player.children = [next];
  page.tick();
  assert.equal(next.playbackRate, 1.5);
  page.enter(null);
  const after = new page.HTMLVideoElement();
  page.enter(after);
  assert.equal(after.playbackRate, 1);
});

test("a video taken away for a moment is waited for, and then given up", () => {
  const page = open();
  const player = new page.Element("div", [new page.HTMLVideoElement()]);
  page.enter(player);
  player.children = [];
  page.tick();
  assert.notEqual(page.last(), null);
  page.tick();
  assert.equal(page.last(), null);
});

test("the site's controls are out of sight while Fetch's are there, and never for longer", async () => {
  const page = open();
  const video = new page.HTMLVideoElement();
  const player = new page.Element("div", [video]);
  page.enter(player);
  page.port().receive({ type: "cover", value: true });
  assert.ok(isMarked(video));
  await settled();
  page.port().receive({ type: "cover", value: false });
  assert.ok(isMarked(video), "until the sheet is gone, or the video would flicker");
  await settled();
  assert.ok(!isMarked(video));
  assert.deepEqual(page.sheets, [true, false]);

  page.port().receive({ type: "cover", value: true });
  player.children = [];
  page.tick();
  page.tick();
  await settled();
  assert.equal(page.sheets.at(-1), false, "without a video");

  player.children = [video];
  page.tick();
  page.port().receive({ type: "cover", value: true });
  page.enter(null);
  await settled();
  assert.equal(page.sheets.at(-1), false, "after fullscreen");
  assert.ok(!isMarked(video));
});

test("with the app gone the page has its own controls back", async () => {
  const page = open();
  page.enter(new page.HTMLVideoElement());
  page.port().receive({ type: "cover", value: true });
  page.port().drop();
  await settled();
  assert.equal(page.sheets.at(-1), false);
});

test("an event that a page makes up changes nothing", () => {
  const page = open();
  const video = new page.HTMLVideoElement();
  page.enter(video);
  video.currentTime = 9;
  video.fire("seeked", false);
  assert.equal(page.last().position, 5);
});

test("the sheet is the user's, in the frame that asks alone", async () => {
  const calls = [];
  let listener;
  const tabs = {
    insertCSS: async (id, sheet) => calls.push(["in", id, plain(sheet)]),
    removeCSS: async (id, sheet) => calls.push(["out", id, plain(sheet)]),
  };
  const context = vm.createContext({ browser: { runtime: { onMessage: { addListener: call => (listener = call) } }, tabs } });
  vm.runInContext(read("background.js"), context);
  await listener({ covered: true }, { tab: { id: 4 }, frameId: 7 });
  await listener({ covered: false }, { tab: { id: 4 }, frameId: 7 });
  assert.deepEqual(calls.map(([way, id]) => [way, id]), [["in", 4], ["out", 4]]);
  assert.equal(calls[0][2].cssOrigin, "user");
  assert.equal(calls[0][2].frameId, 7);
  assert.deepEqual(calls[0][2], calls[1][2], "one is only removed by its own words");
});
