// The page fit helper's script, run as it ships against stand-ins for a page and Gecko's `browser`.
// test_page_fit.py runs this with `node --test`.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";

const script = readFileSync(
  new URL("../../core/engine/src/main/assets/extensions/pagefit/pagefit.js", import.meta.url), "utf8");

/** What the app hears as `event` comes to a page that is `content` tall in a room of 700. */
function told({ content = 700, root = "visible", body = "visible", event = "focusin", target = "field" } = {}) {
  const listeners = {};
  const messages = [];
  const element = overflowY => ({ overflowY, scrollHeight: content, clientHeight: 700 });
  const page = {
    document: { documentElement: element(root), body: body && element(body) },
    getComputedStyle: of => of,
    addEventListener: (type, listener) => { listeners[type] = listener; },
    browser: {
      runtime: {
        sendNativeMessage: async (app, message) => {
          assert.equal(app, "org.iloni.fetch.pagefit");
          messages.push(message.fits);
        },
      },
    },
  };
  page.window = { name: "the page itself" };
  vm.runInNewContext(script, page);
  assert.deepEqual(messages, [], "nothing before a field has the focus");
  listeners[event]({ target: target === "window" ? page.window : target });
  return messages;
}

test("a page no taller than its room fits", () => {
  assert.deepEqual(told(), [true]);
  assert.deepEqual(told({ content: 701 }), [true], "nor by a rounding");
  assert.deepEqual(told({ content: 702 }), [false]);
});

test("one that is held to the screen fits, whatever hangs over", () => {
  for (const held of ["hidden", "clip"]) {
    assert.deepEqual(told({ content: 900, root: held }), [true]);
    assert.deepEqual(told({ content: 900, body: held }), [true]);
    assert.deepEqual(told({ content: 900, root: "auto", body: held }), [false], "the root scrolls all the same");
  }
  assert.deepEqual(told({ content: 900, body: null }), [false]);
});

test("the focus going to a frame counts, and a field losing it does not", () => {
  assert.deepEqual(told({ event: "blur", target: "window" }), [true]);
  assert.deepEqual(told({ event: "blur" }), []);
});
