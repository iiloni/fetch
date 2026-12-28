"use strict";

// Reads Dark Reader's site lists (darkreader/*.config): which sites are dark already, how to
// tell when a site's own dark theme is on, and what to correct on a site once it is darkened.
// The formats and the matching rules are Dark Reader's (src/utils/url.ts and
// src/generators/utils/parse.ts, MIT License, see darkreader/LICENSE).
const DarkSites = (() => {
  const COMMAND = /^[A-Z]+(?: [A-Z]+){0,2}$/;
  const FIX_PROPERTIES = {
    "INVERT": "invert",
    "CSS": "css",
    "IGNORE INLINE STYLE": "ignoreInlineStyle",
    "IGNORE IMAGE ANALYSIS": "ignoreImageAnalysis",
    "IGNORE CSS URL": "ignoreCSSUrl",
  };

  const nonEmptyLines = text => text.split("\n").map(line => line.trim()).filter(Boolean);

  // One entry per block: its address patterns, and its text, parsed only when a page needs it.
  function readBlocks(text) {
    return text
      .replace(/\r/g, "")
      .split(/^\s*={2,}\s*$/m)
      .map(block => {
        const lines = block.split("\n");
        const start = lines.findIndex(line => COMMAND.test(line));
        return start < 0
          ? null
          : { patterns: nonEmptyLines(lines.slice(0, start).join("\n")), body: lines.slice(start) };
      })
      .filter(Boolean);
  }

  // The commands of a block with the text under each.
  function readCommands(body) {
    const commands = new Map();
    let current = null;
    for (const line of body) {
      if (COMMAND.test(line)) {
        current = line;
        commands.set(current, []);
      } else {
        commands.get(current).push(line);
      }
    }
    return new Map([...commands].map(([name, lines]) => [name, lines.join("\n")]));
  }

  function preparePattern(source) {
    if (source.length > 2 && source.startsWith("/") && source.endsWith("/")) {
      try {
        return { regexp: new RegExp(source.slice(1, -1)) };
      } catch {
        return null;
      }
    }
    const exactStart = source.startsWith("^");
    const exactEnd = source.endsWith("$");
    let pattern = source.slice(exactStart ? 1 : 0, exactEnd ? -1 : undefined);
    let protocol = "";
    const scheme = pattern.indexOf("://");
    if (scheme > 0) {
      protocol = pattern.slice(0, scheme + 1);
      pattern = pattern.slice(scheme + 3);
    }
    const slash = pattern.indexOf("/");
    let host = slash < 0 ? pattern : pattern.slice(0, slash);
    let port = "*";
    const colon = host.lastIndexOf(":");
    if (colon >= 0 && colon > host.indexOf("]")) {
      port = host.slice(colon + 1);
      host = host.slice(0, colon);
    }
    return {
      host: host.split(".").reverse(),
      path: pathParts(slash < 0 ? "" : pattern.slice(slash + 1)),
      port,
      protocol,
      exactStart,
      exactEnd,
    };
  }

  function pathParts(path) {
    const parts = path.split("/");
    if (!parts[parts.length - 1]) {
      parts.pop();
    }
    return parts;
  }

  const fits = (pattern, actual) => pattern.every((part, i) => part === "*" || part === actual[i]);

  function matches(pattern, page) {
    if (pattern.regexp) {
      return pattern.regexp.test(page.href);
    }
    const { host, path } = pattern;
    if (
      host.length > page.host.length ||
      path.length > page.path.length ||
      (pattern.exactStart && host.length !== page.host.length) ||
      (pattern.exactEnd && path.length !== page.path.length) ||
      (pattern.port !== "*" && pattern.port !== page.port) ||
      (pattern.protocol && pattern.protocol !== page.protocol) ||
      !fits(host, page.host)
    ) {
      return false;
    }
    // A name stands for itself and its www; only a leading * takes in other subdomains.
    const extra = page.host.length - host.length;
    if (host.length >= 2 && host[host.length - 1] !== "*") {
      if (extra > 1 || (extra === 1 && page.host[page.host.length - 1] !== "www")) {
        return false;
      }
    }
    return fits(path, page.path);
  }

  function readPage(href) {
    const url = new URL(href);
    return {
      href,
      host: url.hostname.split(".").reverse(),
      path: pathParts(url.pathname.slice(1)),
      port: url.port,
      protocol: url.protocol,
    };
  }

  // Values by address pattern, looked up through the pattern's top two host labels, so a page
  // is compared with a few patterns rather than thousands.
  class Index {
    constructor() {
      this.byDomain = new Map();
      this.anywhere = [];
    }

    add(source, value) {
      const pattern = preparePattern(source);
      if (!pattern) {
        return;
      }
      const entry = { pattern, source, value };
      const [top, second] = pattern.host || [];
      if (!second || top === "*" || second === "*") {
        this.anywhere.push(entry);
        return;
      }
      const key = `${second}.${top}`;
      if (!this.byDomain.has(key)) {
        this.byDomain.set(key, []);
      }
      this.byDomain.get(key).push(entry);
    }

    find(page) {
      const near = this.byDomain.get(`${page.host[1]}.${page.host[0]}`) || [];
      return near.concat(this.anywhere).filter(entry => matches(entry.pattern, page));
    }
  }

  // The lists have a few selectors with a typing error. The engine asks an element about each of
  // those to ignore, and one that cannot be read ends its work halfway through the page.
  function isSelector(text) {
    try {
      document.createDocumentFragment().querySelector(text);
      return true;
    } catch {
      return false;
    }
  }

  function readFix(block) {
    const fix = { invert: [], css: "", ignoreInlineStyle: [], ignoreImageAnalysis: [], ignoreCSSUrl: [] };
    for (const [name, text] of readCommands(block.body)) {
      const property = FIX_PROPERTIES[name];
      if (property) {
        fix[property] = property === "css" ? text.trim() : nonEmptyLines(text);
      }
    }
    fix.ignoreInlineStyle = fix.ignoreInlineStyle.filter(isSelector);
    fix.ignoreImageAnalysis = fix.ignoreImageAnalysis.filter(isSelector);
    return fix;
  }

  function combine(common, site) {
    return {
      invert: [...common.invert, ...site.invert],
      css: [common.css, site.css].filter(Boolean).join("\n"),
      ignoreInlineStyle: [...common.ignoreInlineStyle, ...site.ignoreInlineStyle],
      ignoreImageAnalysis: [...common.ignoreImageAnalysis, ...site.ignoreImageAnalysis],
      ignoreCSSUrl: [...common.ignoreCSSUrl, ...site.ignoreCSSUrl],
    };
  }

  function readHint(block) {
    const commands = readCommands(block.body);
    return {
      noDarkTheme: commands.has("NO DARK THEME"),
      systemTheme: commands.has("SYSTEM THEME"),
      target: (commands.get("TARGET") || "").trim(),
      match: nonEmptyLines(commands.get("MATCH") || ""),
    };
  }

  function create({ fixes, hints, dark }) {
    const fixIndex = new Index();
    const hintIndex = new Index();
    const darkIndex = new Index();
    let common = readFix({ body: [] });
    for (const block of readBlocks(fixes)) {
      if (block.patterns[0] === "*") {
        common = readFix(block);
      } else {
        block.patterns.forEach(pattern => fixIndex.add(pattern, block));
      }
    }
    for (const block of readBlocks(hints)) {
      block.patterns.forEach(pattern => hintIndex.add(pattern, block));
    }
    nonEmptyLines(dark).forEach(pattern => darkIndex.add(pattern, true));

    return {
      // What every darkened page gets.
      common,

      // What is known of the page at an address. The fix is null when it is only the common one.
      about(href) {
        const page = readPage(href);
        // Dark Reader applies one site's fix: the one whose first pattern is the longest.
        const block = fixIndex
          .find(page)
          .map(entry => entry.value)
          .reduce((best, next) => (!best || next.patterns[0].length > best.patterns[0].length ? next : best), null);
        const hint = hintIndex.find(page)[0];
        return {
          fix: block ? combine(common, readFix(block)) : null,
          hint: hint ? readHint(hint.value) : null,
          isDark: darkIndex.find(page).length > 0,
        };
      },
    };
  }

  return { create };
})();
