"use strict";

// The inspected tab's requests, and the text of its responses, as background.js asks for them. A
// request that is redirected becomes one for each address.
//
// Bump the manifest's version with any change in this directory, or installed copies stay.
globalThis.FetchNetwork = (() => {
  const MAX_REQUESTS = 300;
  const MAX_PAYLOAD = 16 * 1024;
  const MAX_BODY = 64 * 1024;
  /** Of all bodies in all, in characters: 4 MB, as one may take two bytes. */
  const MAX_BODIES = 2 * 1024 * 1024;
  const MAX_HEADERS = 100;
  const MAX_HEADER = 8 * 1024;
  const MAX_URL = 8 * 1024;
  const WITH_BODY = ["main_frame", "sub_frame", "xmlhttprequest", "script", "stylesheet"];
  const TEXT = /^(?:text\/(?!event-stream)|(?:application|image)\/(?:[\w.-]+\+)?(?:json|xml|javascript|ecmascript)\b)/i;

  const header = (headers, name) => headers?.find(it => it.name.toLowerCase() === name)?.value ?? "";
  const kept = headers =>
    (headers || [])
      .slice(0, MAX_HEADERS)
      .map(({ name, value }) => ({ name: name.slice(0, 256), value: (value ?? "").slice(0, MAX_HEADER) }));

  /** What a request sends, as text; the names and values of a form as its address would have them. */
  function payloadOf(body) {
    if (!body) {
      return null;
    }
    if (body.formData) {
      const fields = Object.entries(body.formData).flatMap(([name, values]) => values.map(value => [name, value]));
      const text = new URLSearchParams(fields).toString();
      return { text: text.slice(0, MAX_PAYLOAD), isCut: text.length > MAX_PAYLOAD };
    }
    const parts = body.raw || [];
    const file = parts.find(part => part.file);
    const bytes = parts.find(part => part.bytes)?.bytes;
    if (!bytes) {
      return file ? { text: "", isCut: true } : null;
    }
    const text = new TextDecoder().decode(new Uint8Array(bytes, 0, Math.min(bytes.byteLength, MAX_PAYLOAD)));
    return { text, isCut: parts.length > 1 || bytes.byteLength > MAX_PAYLOAD };
  }

  function decoderFor(type) {
    const charset = /charset\s*=\s*"?([\w-]+)/i.exec(type)?.[1];
    try {
      return new TextDecoder(charset || "utf-8");
    } catch {
      return new TextDecoder();
    }
  }

  /** Watches `tabId` until closed, and calls `onChange` with a request each time there is more to say of it. */
  return class Network {
    constructor(tabId, onChange) {
      this.onChange = onChange;
      /** Under way, by the engine's own id, which an address keeps when it is redirected. */
      this.requests = new Map();
      this.hops = new Map();
      /** The text of finished responses by the request's id here, the oldest first. */
      this.bodies = new Map();
      this.bodySize = 0;
      this.filters = new Set();
      /** The request of the page showing, or on its way. */
      this.document = null;
      this.listeners = [];
      const filter = { urls: ["*://*/*"], tabId };
      const listen = (event, call, ...more) => {
        const listener = details => {
          try {
            call(details);
          } catch {
            // Never in the way of the request.
          }
        };
        browser.webRequest[event].addListener(listener, filter, ...more);
        this.listeners.push([event, listener]);
      };
      listen("onBeforeRequest", details => this.start(details), ["requestBody"]);
      listen("onSendHeaders", details => this.sent(details), ["requestHeaders"]);
      // Blocking, as the engine takes a filter for the response only until this is answered.
      listen("onHeadersReceived", details => this.answered(details), ["blocking", "responseHeaders"]);
      listen("onBeforeRedirect", details => this.redirected(details));
      listen("onResponseStarted", details => this.receiving(details));
      listen("onCompleted", details => this.ended(details));
      listen("onErrorOccurred", details => this.ended(details));
    }

    close() {
      for (const [event, listener] of this.listeners) {
        browser.webRequest[event].removeListener(listener);
      }
      this.listeners = [];
      // The rest of each response goes to the page without passing here.
      for (const filter of this.filters) {
        release(filter);
      }
      this.filters.clear();
      this.requests.clear();
      this.hops.clear();
      this.bodies.clear();
    }

    start({ requestId, url, method, type, frameId, timeStamp, requestBody }) {
      if (this.requests.size >= MAX_REQUESTS) {
        // One that never ends, such as a long poll, gives way.
        const [oldest] = this.requests.keys();
        this.requests.delete(oldest);
        this.hops.delete(oldest);
      }
      const hop = this.hops.get(requestId) || 0;
      const request = {
        id: `${requestId}.${hop}`,
        url: url.slice(0, MAX_URL),
        method,
        type,
        isFrame: frameId !== 0,
        time: timeStamp,
        payload: payloadOf(requestBody),
        state: "pending",
      };
      this.requests.set(requestId, request);
      if (type === "main_frame") {
        this.document = request.id;
      }
      this.onChange(request);
    }

    /** The request that a new document came by, told once: the next may come without one. */
    takeDocument() {
      const request = this.document;
      this.document = null;
      return request;
    }

    /** Nothing for a request that began before this did. */
    change(details, change) {
      const request = this.requests.get(details.requestId);
      if (request) {
        change(request);
        this.onChange(request);
      }
    }

    sent(details) {
      this.change(details, request => {
        request.sentAt = details.timeStamp;
        request.requestHeaders = kept(details.requestHeaders);
      });
    }

    answered(details) {
      this.change(details, request => {
        request.status = details.statusCode;
        request.statusLine = (details.statusLine || "").slice(0, 256);
        request.responseHeaders = kept(details.responseHeaders);
        request.mimeType = header(details.responseHeaders, "content-type").slice(0, 256);
        if (hasText(details, request.mimeType)) {
          this.keepBody(details.requestId, request);
        }
      });
    }

    redirected(details) {
      this.change(details, request => {
        request.status = details.statusCode || request.status;
        request.state = "redirected";
        request.redirectUrl = (details.redirectUrl || "").slice(0, MAX_URL);
        request.duration = details.timeStamp - request.time;
      });
      this.requests.delete(details.requestId);
      this.hops.set(details.requestId, (this.hops.get(details.requestId) || 0) + 1);
    }

    receiving(details) {
      this.change(details, request => {
        request.status = details.statusCode;
        request.isFromCache = details.fromCache;
        request.waited = details.timeStamp - (request.sentAt || request.time);
      });
    }

    ended(details) {
      this.change(details, request => {
        request.state = details.error ? "failed" : "done";
        request.error = details.error?.slice(0, 256);
        request.status = details.statusCode || request.status;
        request.isFromCache = details.fromCache;
        // GeckoView 162 says 0 of both, whatever went over the network.
        request.requestSize = details.requestSize || null;
        request.responseSize = details.responseSize || lengthOf(request.responseHeaders);
        request.duration = details.timeStamp - request.time;
      });
      this.requests.delete(details.requestId);
      this.hops.delete(details.requestId);
    }

    /** Reads along as the response goes to the page: each piece is passed on before it is looked at. */
    keepBody(requestId, request) {
      const filter = browser.webRequest.filterResponseData(requestId);
      this.filters.add(filter);
      const pieces = [];
      let size = 0;
      let isOver = false;
      const finish = isCut => {
        release(filter);
        this.filters.delete(filter);
        if (!isOver && this.listeners.length) {
          isOver = true;
          this.addBody(request, pieces, isCut);
        }
      };
      filter.ondata = ({ data }) => {
        filter.write(data);
        if (!isOver) {
          pieces.push(new Uint8Array(data, 0, Math.min(data.byteLength, MAX_BODY - size)).slice());
          size += data.byteLength;
          if (size > MAX_BODY) {
            finish(true);
          }
        }
      };
      filter.onstop = () => finish(false);
      filter.onerror = () => {
        isOver = true;
        this.filters.delete(filter);
      };
    }

    addBody(request, pieces, isCut) {
      const decoder = decoderFor(request.mimeType);
      const text = pieces.map(piece => decoder.decode(piece, { stream: true })).join("");
      this.bodies.set(request.id, { text, isCut });
      this.bodySize += text.length;
      for (const [id, body] of this.bodies) {
        if (this.bodySize <= MAX_BODIES || id === request.id) {
          break;
        }
        this.bodies.delete(id);
        this.bodySize -= body.text.length;
      }
      request.hasBody = true;
      this.onChange(request);
    }
  };

  function hasText({ type, statusCode, responseHeaders }, mimeType) {
    return (
      WITH_BODY.includes(type) &&
      statusCode >= 200 &&
      (statusCode < 300 || statusCode >= 400) &&
      TEXT.test(mimeType) &&
      // What becomes a download is not the page's to show.
      !/^\s*attachment/i.test(header(responseHeaders, "content-disposition"))
    );
  }

  /** What the server said it would send, as it went over the network. */
  function lengthOf(headers) {
    const length = header(headers, "content-length");
    return /^\d{1,15}$/.test(length) ? Number(length) : null;
  }

  function release(filter) {
    try {
      filter.disconnect();
    } catch {
      // Over already.
    }
  }
})();
