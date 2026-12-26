"use strict";

// Pictures of a page's values, small enough to keep and to send (DevConsoleMessages.kt reads them):
// { kind, text, properties: [{ name, value }], omitted }. A picture never runs the page's code. It
// looks at values as the engine has them, not as the page may have changed them, reads no
// getter and leaves a Proxy closed, whose traps would tell the page that it is being looked at.
//
// Bump the manifest's version with any change in this directory, or installed copies stay.
globalThis.FetchDescribe = (() => {
  const MAX_DEPTH = 3;
  const MAX_PROPERTIES = 50;
  /** Of all the text in one entry, names included. */
  const MAX_TEXT = 4096;
  /** What a value costs beside its text, so that many empty ones come to an end too. */
  const VALUE_COST = 8;

  // Only a content script has these. In the background page, a value is a copy already.
  const isInPage = typeof XPCNativeWrapper === "function";
  /** `value` as the engine made it, without what the page put on or over it. */
  const native = value => (isInPage ? XPCNativeWrapper(value) : value);
  /** `value` as its page has it. */
  const own = value => (isInPage ? XPCNativeWrapper.unwrap(value) : value);

  function methodStillNative(page) {
    for (const [type, name] of [["Map", "get"], ["Set", "has"], ["WeakMap", "get"], ["Date", "getTime"]]) {
      try {
        const method = page[type].prototype[name];
        // A Proxy or a bound function shows no name there.
        if (new RegExp(`^function ${name}\\(\\)\\s*\\{\\s*\\[native code\\]\\s*\\}$`).test(Function.prototype.toString.call(method))) {
          return method;
        }
      } catch {
        // The page has taken it away.
      }
    }
    return null;
  }

  const classOf = value => Object.prototype.toString.call(value).slice(8, -1);
  /**
   * A method of the page's own that is still the engine's (`isProxy`): in a document that was open before, the page can
   * have replaced some. To one of this script's, or one seen through the engine's view of the page, everything of the
   * page's would be a Proxy.
   */
  const methodOfPage = isInPage ? methodStillNative(window.wrappedJSObject) : null;
  /** `call`, for the page to call back; its own realm may not call into this one otherwise. */
  const callback = call => (isInPage ? exportFunction(call, window) : call);
  const isObject = value => (typeof value === "object" && value !== null) || typeof value === "function";

  const attempt = (read, otherwise) => {
    try {
      return read();
    } catch {
      return otherwise;
    }
  };

  /** The value of a property that is only data; never calls a getter. */
  const dataOf = (object, name) => attempt(() => Object.getOwnPropertyDescriptor(object, name)?.value, undefined);

  class Picture {
    constructor() {
      this.left = MAX_TEXT;
      this.above = [];
    }

    text(text) {
      const full = String(text);
      const cut = full.slice(0, Math.max(0, this.left));
      this.left -= cut.length;
      return cut.length < full.length ? `${cut}…` : cut;
    }

    of(value, depth = 0) {
      this.left -= VALUE_COST;
      if (value === null) {
        return { kind: "null", text: "null" };
      }
      switch (typeof value) {
        case "undefined":
          return { kind: "undefined", text: "undefined" };
        case "string":
          return { kind: "string", text: this.text(value) };
        case "number":
          return { kind: "number", text: Object.is(value, -0) ? "-0" : String(value) };
        case "bigint":
          return { kind: "number", text: this.text(`${value}n`) };
        case "boolean":
          return { kind: "boolean", text: String(value) };
        case "symbol":
          return { kind: "symbol", text: this.text(String(value)) };
      }
      return attempt(() => this.ofObject(value, depth), { kind: "object", text: "Object" });
    }

    ofObject(value, depth) {
      const seen = native(value);
      if (isProxy(value)) {
        return { kind: "object", text: "Proxy" };
      }
      if (typeof value === "function") {
        const name = dataOf(own(value), "name");
        return { kind: "function", text: this.text(`ƒ ${typeof name === "string" ? name : ""}()`) };
      }
      const type = classOf(seen);
      if (type === "Error" || type === "DOMException") {
        return { kind: "error", text: this.text(errorText(seen)) };
      }
      if (type === "Date") {
        return { kind: "object", text: attempt(() => Date.prototype.toISOString.call(seen), "Invalid Date") };
      }
      if (type === "RegExp") {
        return { kind: "object", text: this.text(`/${seen.source}/${seen.flags}`) };
      }
      const node = nodeText(seen);
      if (node) {
        return { kind: "node", text: this.text(node) };
      }
      if (this.above.includes(own(value))) {
        return { kind: "circular", text: "[Circular]" };
      }
      return this.withProperties(own(value), seen, type, depth);
    }

    withProperties(value, seen, type, depth) {
      const isArray = type === "Array";
      const size = isArray ? value.length : type === "Map" || type === "Set" ? seen.size : null;
      const name = type === "Object" ? className(value) : type;
      const picture = {
        kind: isArray ? "array" : "object",
        text: this.text(size === null ? name : `${name}(${size})`),
        properties: [],
        omitted: 0,
      };
      const entries = entriesOf(value, seen, type);
      this.above.push(value);
      for (const [key, read] of entries.first) {
        if (depth >= MAX_DEPTH || this.left <= 0) {
          break;
        }
        picture.properties.push({ name: this.text(key), value: read(property => this.of(property, depth + 1)) });
      }
      this.above.pop();
      picture.omitted = entries.count - picture.properties.length;
      return picture;
    }
  }

  const GETTER = { kind: "getter", text: "(…)" };

  /** What is in `value`: how much, and its first few as a name and a way to picture each. */
  function entriesOf(value, seen, type) {
    if (type === "Map" || type === "Set") {
      const first = [];
      const add = callback((item, key) => {
        if (first.length < MAX_PROPERTIES) {
          const name = type === "Set" ? String(first.length) : isObject(key) ? classOf(native(key)) : String(key);
          first.push([name, picture => picture(item)]);
        }
      });
      seen.forEach(add);
      return { count: seen.size, first };
    }
    if (type !== "Array" && type !== "Object") {
      // A typed array can be huge and a Promise or a Window has nothing of its own to show.
      return { count: 0, first: [] };
    }
    const isArray = type === "Array";
    const names = isArray
      ? Array.from({ length: Math.min(value.length, MAX_PROPERTIES) }, (_, index) => String(index))
      : Object.keys(value);
    const first = names.slice(0, MAX_PROPERTIES).map(name => {
      const property = Object.getOwnPropertyDescriptor(value, name);
      return [name, picture => (property && !("value" in property) ? GETTER : picture(property?.value))];
    });
    return { count: isArray ? value.length : names.length, first };
  }

  function className(value) {
    const prototype = Object.getPrototypeOf(value);
    if (prototype === null || isProxy(prototype)) {
      return "Object";
    }
    const made = dataOf(prototype, "constructor");
    const name = typeof made === "function" && !isProxy(made) ? dataOf(made, "name") : null;
    return typeof name === "string" && name ? name : "Object";
  }

  /**
   * Whether `value` is a Proxy, which is to be known before anything else is asked of it. The engine's view of one
   * looks like an empty object, array or function. But a method of another class refuses it by its real name, and
   * without a trap being run (`methodOfPage`).
   */
  function isProxy(value) {
    if (!isInPage || !["Object", "Array", "Function"].includes(classOf(native(value)))) {
      return false;
    }
    if (!methodOfPage) {
      // Nothing to tell by, so everything stays closed.
      return true;
    }
    try {
      Reflect.apply(methodOfPage, own(value), []);
      return false;
    } catch (error) {
      return /\bProxy$/.test(error.message);
    }
  }

  function errorText(error) {
    const line = `${error.name}: ${error.message}`;
    const stack = attempt(() => error.stack, "");
    return typeof stack === "string" && stack ? `${line}\n${stack.trimEnd()}` : line;
  }

  function nodeText(value) {
    if (typeof Node !== "function" || !(value instanceof Node)) {
      return null;
    }
    if (value.nodeType !== Node.ELEMENT_NODE) {
      return value.nodeName;
    }
    const id = value.id && typeof value.id === "string" ? `#${value.id}` : "";
    return [value.localName + id, ...Array.from(value.classList).slice(0, 5)].join(".");
  }

  /** console.log's own substitutions (`%s`, `%c` and so on), as one string and the values left over. */
  function format(values) {
    const [first, ...rest] = values;
    if (typeof first !== "string" || !rest.length || !first.includes("%")) {
      return values;
    }
    const text = first.slice(0, MAX_TEXT).replace(/%(?:\.\d+)?([sdifoOc%])/g, (all, kind) => {
      if (kind === "%") {
        return "%";
      }
      if (!rest.length) {
        return all;
      }
      if ("oO".includes(kind) || (isObject(rest[0]) && kind !== "c")) {
        return new Picture().of(rest.shift()).text;
      }
      const value = rest.shift();
      switch (kind) {
        case "c":
          return "";
        case "s":
          return String(value);
        case "f":
          return attempt(() => String(parseFloat(value)), "NaN");
        default:
          return attempt(() => String(parseInt(value)), "NaN");
      }
    });
    return [text, ...rest];
  }

  return {
    /** Pictures of one entry's `values`, which share its limit. */
    all(values) {
      const picture = new Picture();
      return format(values)
        .slice(0, MAX_PROPERTIES)
        .map(value => picture.of(value));
    },
    one: value => new Picture().of(value),
  };
})();
