"use strict";
// Everything runs here, in the page. No request leaves it except the sample, which is on this site.
(() => {
  const $ = (id) => document.getElementById(id);
  const MASK = "••••";
  const SLOW_MS = 1000;
  const BODY_LINES_AT_ONCE = 1500;
  const CHUNK = 250;
  const LINE_PX = 19.5;

  // ---------- Small helpers ----------

  const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
  const plural = (n, one, many = one + "s") => `${n.toLocaleString("en-US")} ${n === 1 ? one : many}`;
  const isObj = (v) => v !== null && typeof v === "object" && !Array.isArray(v);
  const int = (v) => (Number.isInteger(v) ? v : null);
  const ms = (v) => (Number.isFinite(v) && v >= 0 ? Math.round(v) : null);

  function fmtDuration(ms) {
    if (ms == null || ms < 0) return "—";
    return ms < 1000 ? `${ms} ms` : `${(ms / 1000).toFixed(2)} s`;
  }
  function fmtSize(bytes) {
    if (bytes == null || bytes < 0) return "—";
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1048576) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / 1048576).toFixed(1)} MB`;
  }

  // Times read in the device's own time zone when the manifest names one, so they match what QA saw.
  let zone;
  const formats = {};
  function fmt(kind, ms) {
    if (ms == null || !Number.isFinite(ms)) return "—";
    if (!formats[kind]) {
      const opts = { hour12: false, timeZone: zone };
      if (kind === "date") Object.assign(opts, { day: "numeric", month: "short", year: "numeric", hour: "2-digit", minute: "2-digit" });
      if (kind === "clock") Object.assign(opts, { hour: "2-digit", minute: "2-digit", second: "2-digit" });
      if (kind === "minute") Object.assign(opts, { hour: "2-digit", minute: "2-digit" });
      if (kind === "full") Object.assign(opts, { day: "numeric", month: "short", year: "numeric", hour: "2-digit", minute: "2-digit", second: "2-digit", fractionalSecondDigits: 3 });
      formats[kind] = new Intl.DateTimeFormat("en-GB", opts);
    }
    return formats[kind].format(new Date(ms));
  }
  function setZone(tz) {
    zone = undefined;
    for (const k in formats) delete formats[k];
    if (!tz) return;
    try {
      new Intl.DateTimeFormat("en-GB", { timeZone: tz });
      zone = tz;
    } catch { /* unknown zone: the viewer's own */ }
  }

  function parseUrl(url) {
    try {
      const u = new URL(url);
      return { host: u.host, path: u.pathname || "/", query: u.search };
    } catch {
      const m = /^[a-z][a-z0-9+.-]*:\/\/([^/?#]*)([^?#]*)(\?[^#]*)?/i.exec(url || "");
      return m ? { host: m[1], path: m[2] || "/", query: m[3] || "" } : { host: "", path: url || "", query: "" };
    }
  }
  const header = (headers, name) => {
    const h = (headers || []).find((x) => String(x.name).toLowerCase() === name);
    return h ? String(h.value) : null;
  };

  const REASONS = {
    100: "Continue", 101: "Switching Protocols", 200: "OK", 201: "Created", 202: "Accepted", 203: "Non-Authoritative Information",
    204: "No Content", 205: "Reset Content", 206: "Partial Content", 300: "Multiple Choices", 301: "Moved Permanently", 302: "Found",
    303: "See Other", 304: "Not Modified", 307: "Temporary Redirect", 308: "Permanent Redirect", 400: "Bad Request",
    401: "Unauthorized", 402: "Payment Required", 403: "Forbidden", 404: "Not Found", 405: "Method Not Allowed",
    406: "Not Acceptable", 407: "Proxy Authentication Required", 408: "Request Timeout", 409: "Conflict", 410: "Gone",
    411: "Length Required", 412: "Precondition Failed", 413: "Content Too Large", 414: "URI Too Long",
    415: "Unsupported Media Type", 416: "Range Not Satisfiable", 417: "Expectation Failed", 418: "I'm a teapot",
    421: "Misdirected Request", 422: "Unprocessable Content", 423: "Locked", 425: "Too Early", 426: "Upgrade Required",
    428: "Precondition Required", 429: "Too Many Requests", 431: "Request Header Fields Too Large",
    451: "Unavailable For Legal Reasons", 500: "Internal Server Error", 501: "Not Implemented", 502: "Bad Gateway",
    503: "Service Unavailable", 504: "Gateway Timeout", 505: "HTTP Version Not Supported", 511: "Network Authentication Required",
  };

  const ICONS = {
    error: '<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 7.5v5.5M12 16.5v.01"/></svg>',
    freeze: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M10.3 4.2 2.7 17.5A2 2 0 0 0 4.4 20.5h15.2a2 2 0 0 0 1.7-3L13.7 4.2a2 2 0 0 0-3.4 0z"/><path d="M12 9.5v4M12 17v.01"/></svg>',
    crumb: '<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="3"/></svg>',
  };

  async function copyText(button, text) {
    try {
      await navigator.clipboard.writeText(text);
    } catch {
      const area = document.createElement("textarea");
      area.value = text;
      document.body.append(area);
      area.select();
      document.execCommand("copy");
      area.remove();
    }
    const label = button.dataset.label || button.textContent;
    button.dataset.label = label;
    button.textContent = "✓ Copied";
    button.classList.add("done");
    clearTimeout(button._t);
    button._t = setTimeout(() => {
      button.textContent = label;
      button.classList.remove("done");
    }, 1200);
  }

  // ---------- Zip reader: the central directory, then stored or deflate entries ----------

  class FileError extends Error {
    constructor(title, text) {
      super(title);
      this.title = title;
      this.text = text;
    }
  }
  const DAMAGED = () => new FileError("This file is damaged.", "It looks like a zip, but its contents can't be read. Ask for the session again.");

  let crcTable;
  function crc32(bytes) {
    if (!crcTable) {
      crcTable = new Uint32Array(256);
      for (let i = 0; i < 256; i++) {
        let c = i;
        for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
        crcTable[i] = c >>> 0;
      }
    }
    let crc = 0xffffffff;
    for (let i = 0; i < bytes.length; i++) crc = crcTable[(crc ^ bytes[i]) & 0xff] ^ (crc >>> 8);
    return (crc ^ 0xffffffff) >>> 0;
  }

  const canInflate = (() => {
    try {
      new DecompressionStream("deflate-raw");
      return true;
    } catch {
      return false;
    }
  })();

  function readZip(buffer) {
    const bytes = new Uint8Array(buffer);
    const view = new DataView(buffer);
    let end = -1;
    for (let i = bytes.length - 22; i >= Math.max(0, bytes.length - 65557); i--) {
      if (view.getUint32(i, true) === 0x06054b50) {
        end = i;
        break;
      }
    }
    if (end < 0) throw DAMAGED();
    const count = view.getUint16(end + 10, true);
    let p = view.getUint32(end + 16, true);
    if (p === 0xffffffff || count === 0xffff) throw new FileError("This file is too large to open here.", "It uses the ZIP64 format, which Bugeye never writes.");
    const entries = new Map();
    const names = new TextDecoder();
    for (let n = 0; n < count; n++) {
      if (p + 46 > bytes.length || view.getUint32(p, true) !== 0x02014b50) throw DAMAGED();
      const nameLength = view.getUint16(p + 28, true);
      const entry = {
        flags: view.getUint16(p + 8, true),
        method: view.getUint16(p + 10, true),
        crc: view.getUint32(p + 16, true),
        compressed: view.getUint32(p + 20, true),
        size: view.getUint32(p + 24, true),
        offset: view.getUint32(p + 42, true),
      };
      const name = names.decode(bytes.subarray(p + 46, p + 46 + nameLength));
      entries.set(name, entry);
      p += 46 + nameLength + view.getUint16(p + 30, true) + view.getUint16(p + 32, true);
    }

    async function read(name) {
      const e = entries.get(name);
      if (!e) return null;
      const at = e.offset;
      if (at + 30 > bytes.length || view.getUint32(at, true) !== 0x04034b50) throw DAMAGED();
      const start = at + 30 + view.getUint16(at + 26, true) + view.getUint16(at + 28, true);
      if (start + e.compressed > bytes.length) throw DAMAGED();
      const raw = bytes.subarray(start, start + e.compressed);
      if (e.flags & 1) throw new FileError("This file is encrypted.", "Bugeye sessions are never encrypted, so this isn't one.");
      let out;
      if (e.method === 0) out = raw;
      else if (e.method === 8) {
        if (!canInflate) {
          throw new FileError("This browser can't unzip the file.", "Open it in a recent Chrome, Edge, Firefox or Safari (16.4 or later).");
        }
        try {
          const stream = new Blob([raw]).stream().pipeThrough(new DecompressionStream("deflate-raw"));
          out = new Uint8Array(await new Response(stream).arrayBuffer());
        } catch {
          throw DAMAGED();
        }
      } else throw new FileError("This zip uses a compression Bugeye never writes.", `Entry ${name} uses method ${e.method}.`);
      if (out.length !== e.size || crc32(out) !== e.crc) throw DAMAGED();
      return out;
    }
    return { names: [...entries.keys()], read };
  }

  const utf8 = new TextDecoder("utf-8");
  const text = (bytes) => utf8.decode(bytes).replace(/^﻿/, "");

  // ---------- Reading a session ----------

  function docOf(json, format) {
    if (!isObj(json) || json.format !== format) return { problem: "isn't the document it should be" };
    if (!Number.isInteger(json.version) || json.version < 1) return { problem: "has no readable version" };
    if (json.version > 1) return { problem: "was saved with a newer Bugeye" };
    return { doc: json };
  }

  async function openBytes(buffer, fileName) {
    const head = new Uint8Array(buffer, 0, Math.min(4, buffer.byteLength));
    const isZip = head[0] === 0x50 && head[1] === 0x4b;
    if (!isZip) {
      let json;
      try {
        json = JSON.parse(text(new Uint8Array(buffer)));
      } catch {
        throw new FileError("This isn't a Bugeye session.", "Open a .bugeye file from Share session, or a .har file.");
      }
      if (isObj(json) && isObj(json.log) && Array.isArray(json.log.entries)) {
        return { kind: "har", fileName, manifest: null, har: json.log, problems: [] };
      }
      if (isObj(json) && json.format === "bugeye/session") {
        throw new FileError("That's only the manifest.", "Open the whole .bugeye file it came from.");
      }
      throw new FileError("This isn't a Bugeye session.", "Open a .bugeye file from Share session, or a .har file.");
    }

    const zip = readZip(buffer);
    const manifestBytes = await zip.read("manifest.json");
    if (!manifestBytes) throw new FileError("This isn't a Bugeye session.", "It's a zip, but it has no manifest.json.");
    let manifest;
    try {
      manifest = JSON.parse(text(manifestBytes));
    } catch {
      throw new FileError("This file is damaged.", "Its manifest can't be read.");
    }
    if (!isObj(manifest) || manifest.format !== "bugeye/session") {
      throw new FileError("This isn't a Bugeye session.", "Its manifest describes something else.");
    }
    if (!Number.isInteger(manifest.version) || manifest.version < 1) throw new FileError("This file is damaged.", "Its manifest has no readable version.");
    if (manifest.version > 1) {
      throw new FileError("Saved with a newer Bugeye.", `This session uses format version ${manifest.version}, and this viewer reads version 1. Reload the page to get the newest viewer.`);
    }

    const session = { kind: "bugeye", fileName, manifest, problems: [] };
    const listed = Array.isArray(manifest.files) ? manifest.files : [];
    const load = async (name, parse) => {
      if (!zip.names.includes(name)) {
        if (listed.includes(name)) session.problems.push(`${name} is listed but missing`);
        return;
      }
      try {
        const bytes = await zip.read(name);
        await parse(bytes);
      } catch (error) {
        session.problems.push(error instanceof FileError ? `${name} is damaged` : `${name} can't be read`);
      }
    };
    const json = (name, format, key, apply) =>
      load(name, (bytes) => {
        const { doc, problem } = docOf(JSON.parse(text(bytes)), format);
        if (problem) session.problems.push(`${name} ${problem}`);
        else apply(doc[key], doc);
      });

    await load("network.har", (bytes) => {
      const har = JSON.parse(text(bytes));
      if (!isObj(har) || !isObj(har.log)) throw new Error("not a HAR");
      session.har = har.log;
    });
    await json("events.json", "bugeye/events", "events", (v) => (session.events = Array.isArray(v) ? v : []));
    await load("crashes.jsonl", (bytes) => (session.crashes = readCrashLog(text(bytes), session)));
    await json("web-trail.json", "bugeye/web-trail", "visits", (v) => (session.visits = Array.isArray(v) ? v : []));
    await json("launch-stats.json", "bugeye/launch-stats", "samples", (v) => (session.launch = Array.isArray(v) ? v : []));
    await json("flags.json", "bugeye/flags", "overrides", (v) => (session.flags = isObj(v) ? v : {}));
    await json("mock-rules.json", "bugeye/mock-rules", "rules", (v) => (session.rules = Array.isArray(v) ? v : []));
    await load("app-data.json", (bytes) => {
      try {
        const { doc } = docOf(JSON.parse(text(bytes)), "bugeye/app-data");
        if (!doc) throw new Error("not app data");
        const list = (v) => (Array.isArray(v) ? v.filter(isObj) : []);
        session.appData = { info: list(doc.info), choices: list(doc.choices), data: list(doc.data) };
      } catch {
        session.appData = { broken: true };
      }
    });
    await load("screenshot.png", (bytes) => {
      if (bytes.length) session.screenshot = URL.createObjectURL(new Blob([bytes], { type: "image/png" }));
    });
    return session;
  }

  function readCrashLog(source, session) {
    const lines = source.split("\n").filter((l) => l.trim());
    if (!lines.length) return [];
    const head = docOf(JSON.parse(lines[0]), "bugeye/crash-log");
    if (head.problem) {
      session.problems.push(`crashes.jsonl ${head.problem}`);
      return [];
    }
    const out = [];
    for (const line of lines.slice(1)) {
      try {
        const r = JSON.parse(line);
        if (isObj(r) && typeof r.kind === "string") out.push(r);
      } catch { /* one bad line never hides the rest */ }
    }
    return out;
  }

  // ---------- HAR to calls ----------

  function toCalls(log) {
    const calls = (log.entries || []).filter(isObj).map((e, index) => {
      const req = isObj(e.request) ? e.request : {};
      const res = isObj(e.response) ? e.response : {};
      const b = isObj(e._bugeye) ? e._bugeye : {};
      const content = isObj(res.content) ? res.content : {};
      const status = int(res.status) || 0;
      const state = b.state || (status === 0 && res._error ? "failed" : status === 0 ? "inFlight" : "completed");
      const url = String(req.url || "");
      const parts = parseUrl(url);
      const timings = isObj(e.timings) ? e.timings : {};
      const reqState = isObj(b.requestBodyState) ? b.requestBodyState : null;
      const resState = isObj(b.responseBodyState) ? b.responseBodyState : null;
      const started = Date.parse(e.startedDateTime);
      return {
        key: String(b.id || `entry-${index}`).toLowerCase(),
        index,
        started: Number.isFinite(started) ? started : null,
        method: String(req.method || "GET").toUpperCase(),
        url,
        ...parts,
        state,
        status,
        statusText: res.statusText || "",
        error: res._error || null,
        duration: state === "inFlight" ? null : ms(e.time),
        wait: ms(timings.wait),
        receive: ms(timings.receive),
        reqHeaders: Array.isArray(req.headers) ? req.headers : [],
        query: Array.isArray(req.queryString) ? req.queryString : [],
        resHeaders: Array.isArray(res.headers) ? res.headers : [],
        reqBody: bodyOf(reqState, req.postData && req.postData.text, req.postData && req.postData._encoding, req.postData ? req.postData.mimeType : header(req.headers, "content-type"), int(req.bodySize)),
        resBody: status === 0 && !content.text
          ? bodyOf(resState || { state: "absent" }, null, null, null, null)
          : bodyOf(resState, content.text, content.encoding, content.mimeType, int(content.size)),
        mock: isObj(b.mock) ? b.mock : null,
        hop: b.redirectHop === true,
        redirectURL: res.redirectURL || header(res.headers, "location") || "",
      };
    });
    calls.sort((a, b) => (a.started ?? 0) - (b.started ?? 0) || a.index - b.index);
    linkChains(calls);
    return calls.reverse();
  }

  function bodyOf(stateObj, textValue, encoding, mime, size) {
    const hasText = typeof textValue === "string";
    const state = stateObj && stateObj.state ? stateObj.state : hasText ? "captured" : "absent";
    return {
      state,
      text: hasText ? textValue : null,
      base64: encoding === "base64",
      mime: mime && mime !== "x-unknown" ? String(mime) : "",
      bytes: stateObj && int(stateObj.byteCount) != null ? stateObj.byteCount : state === "absent" ? 0 : size != null && size >= 0 ? size : hasText ? new Blob([textValue]).size : null,
      reason: stateObj && stateObj.reason ? String(stateObj.reason) : "",
    };
  }

  // A hop links to the next call to the URL it pointed at (the same URL for an auth retry).
  function linkChains(calls) {
    const claimed = new Set();
    for (let i = 0; i < calls.length; i++) {
      const hop = calls[i];
      if (!hop.hop) continue;
      let target = hop.url;
      if (hop.redirectURL) {
        try {
          target = new URL(hop.redirectURL, hop.url).href;
        } catch { /* keep the hop's own URL */ }
      }
      let next = null;
      for (let j = i + 1; j < calls.length && !next; j++) {
        if (!claimed.has(j) && sameUrl(calls[j].url, target)) next = j;
      }
      if (next == null) continue;
      claimed.add(next);
      hop.next = calls[next];
      calls[next].prev = hop;
    }
    for (const c of calls) {
      if (!c.prev && c.next) {
        const chain = [];
        for (let x = c; x; x = x.next) chain.push(x);
        for (const x of chain) x.chain = chain;
      }
    }
  }
  function sameUrl(a, b) {
    try {
      return new URL(a).href === new URL(b).href;
    } catch {
      return a === b;
    }
  }

  const isFailure = (c) => c.state === "failed" || c.status >= 400;
  function tone(c) {
    if (c.state === "inFlight") return "";
    if (c.state === "failed" || c.status >= 500 || c.error) return "bad";
    if (c.status >= 400) return "warn";
    if (c.status >= 200 && c.status < 300) return "ok";
    return "";
  }
  const statusLabel = (c) => (c.state === "inFlight" ? "" : c.status ? String(c.status) : c.state === "failed" ? "ERR" : "—");
  // The server's own phrase when it sent one, else the standard one, as the app titles a call.
  function statusTitle(c) {
    if (c.status && c.state !== "inFlight") {
      const band = ["Informational", "Success", "Redirection", "Client error", "Server error"][Math.floor(c.status / 100) - 1];
      return c.statusText.trim() || REASONS[c.status] || band || "Unknown status";
    }
    if (c.state === "failed" || c.error) return "Request failed";
    return c.state === "inFlight" ? "In flight" : "Completed";
  }
  function hopLabel(c) {
    if (!c.hop) return null;
    if (!c.status) return "Retry";
    if (c.status >= 300 && c.status < 400) return `Redirect ${c.status}`;
    if (c.status === 401) return `Auth retry ${c.status}`;
    if (c.status === 407) return `Proxy auth ${c.status}`;
    return `Retry ${c.status}`;
  }
  function hopMessage(c) {
    if (c.status >= 300 && c.status < 400) return "The response that sent the call on.";
    if (c.status === 401) return "The server asked for credentials, and the call was sent again with them.";
    if (c.status === 407) return "The proxy asked for credentials, and the call was sent again with them.";
    return "The client sent the call again after this response.";
  }
  const tileHtml = (c, big) =>
    `<span class="tile${big ? " big" : ""} ${tone(c)}${c.state === "inFlight" ? " flight" : ""}"${c.state === "inFlight" ? ' aria-label="In flight"' : ""}>${esc(statusLabel(c))}</span>`;

  function curl(c, masked) {
    const q = (s) => `'${String(s).replace(/'/g, "'\\''")}'`;
    const body = c.reqBody.state === "captured" && !c.reqBody.base64 ? c.reqBody.text : null;
    // A masked body changed length, so a recorded Content-Length would hang the replay.
    const dropLength = masked && body != null && body.includes(MASK);
    let out = `curl -X ${c.method}`;
    for (const h of c.reqHeaders) {
      if (dropLength && String(h.name).toLowerCase() === "content-length") continue;
      out += ` \\\n  -H ${q(`${h.name}: ${h.value}`)}`;
    }
    if (body != null) out += ` \\\n  --data-raw ${q(body)}`;
    return `${out} \\\n  ${q(c.url)}`;
  }

  // ---------- JSON: Bugeye's body look ----------

  const NUMBER = /-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?/y;
  const HEX4 = /^[0-9a-fA-F]{4}$/;

  // Strict RFC 8259. Lines are {d: depth, t: [class, text, class, text, ...]} with every token's original text.
  function formatJson(src) {
    const n = src.length;
    let i = 0;
    const skip = () => {
      while (i < n) {
        const c = src.charCodeAt(i);
        if (c === 32 || c === 10 || c === 13 || c === 9) i++;
        else break;
      }
    };
    skip();
    const first = src.charCodeAt(i);
    if (first !== 123 && first !== 91) return { lines: null, note: "" };
    const bad = { lines: null, note: "Not valid JSON, shown as received" };
    const lines = [];
    let cur = { d: 0, t: [] };
    lines.push(cur);
    const stack = [];
    const stringEnd = () => {
      let j = i + 1;
      for (;;) {
        if (j >= n) return -1;
        const c = src.charCodeAt(j);
        if (c === 34) return j + 1;
        if (c === 92) {
          const e = src.charCodeAt(j + 1);
          if (e === 34 || e === 92 || e === 47 || e === 98 || e === 102 || e === 110 || e === 114 || e === 116) j += 2;
          else if (e === 117 && HEX4.test(src.substr(j + 2, 4))) j += 6;
          else return -1;
        } else if (c < 32) return -1;
        else j++;
      }
    };
    let state = 0; // 0 a value, 1 after a value, 2 a key
    for (;;) {
      skip();
      if (state === 0) {
        if (i >= n) return bad;
        const c = src.charCodeAt(i);
        if (c === 123 || c === 91) {
          if (stack.length >= 512) return { lines: null, note: "Nested too deeply to format, shown as received" };
          const close = c === 123 ? 125 : 93;
          i++;
          skip();
          if (src.charCodeAt(i) === close) {
            cur.t.push("p", c === 123 ? "{}" : "[]");
            i++;
            state = 1;
            continue;
          }
          cur.t.push("p", c === 123 ? "{" : "[");
          stack.push(c);
          cur = { d: stack.length, t: [] };
          lines.push(cur);
          state = c === 123 ? 2 : 0;
          continue;
        }
        if (c === 34) {
          const e = stringEnd();
          if (e < 0) return bad;
          cur.t.push("s", src.slice(i, e));
          i = e;
        } else if (c === 116 && src.startsWith("true", i)) {
          cur.t.push("l", "true");
          i += 4;
        } else if (c === 102 && src.startsWith("false", i)) {
          cur.t.push("l", "false");
          i += 5;
        } else if (c === 110 && src.startsWith("null", i)) {
          cur.t.push("l", "null");
          i += 4;
        } else {
          NUMBER.lastIndex = i;
          const m = NUMBER.exec(src);
          if (!m) return bad;
          cur.t.push("n", m[0]);
          i += m[0].length;
        }
        state = 1;
        continue;
      }
      if (state === 2) {
        if (src.charCodeAt(i) !== 34) return bad;
        const e = stringEnd();
        if (e < 0) return bad;
        cur.t.push("k", src.slice(i, e));
        i = e;
        skip();
        if (src.charCodeAt(i) !== 58) return bad;
        i++;
        cur.t.push("p", ": ");
        state = 0;
        continue;
      }
      if (!stack.length) {
        if (i < n) return bad;
        break;
      }
      const c = src.charCodeAt(i);
      const top = stack[stack.length - 1];
      if (c === 44) {
        cur.t.push("p", ",");
        i++;
        cur = { d: stack.length, t: [] };
        lines.push(cur);
        state = top === 123 ? 2 : 0;
      } else if (c === (top === 123 ? 125 : 93)) {
        stack.pop();
        i++;
        cur = { d: stack.length, t: ["p", top === 123 ? "}" : "]"] };
        lines.push(cur);
        state = 1;
      } else return bad;
    }
    return { lines, note: "" };
  }

  // Unordered maps (event properties) list their keys sorted.
  const sorted = (v) =>
    Array.isArray(v) ? v.map(sorted) : isObj(v) ? Object.fromEntries(Object.keys(v).sort().map((k) => [k, sorted(v[k])])) : v;

  function lineHtml(line) {
    let h = `<div class="ln" style="--d:${line.d}">${"  ".repeat(line.d)}`;
    const t = line.t;
    for (let j = 0; j < t.length; j += 2) h += `<span class="${t[j]}">${esc(t[j + 1])}</span>`;
    return h + "</div>";
  }
  const plainLineHtml = (line) => `<div class="ln">${esc(line) || " "}</div>`;
  const plainText = (lines) => lines.map((l) => "  ".repeat(l.d) + l.t.filter((_, j) => j % 2).join("")).join("\n");

  const formatCache = new Map();
  function formatted(cacheKey, source) {
    if (cacheKey && formatCache.has(cacheKey)) return formatCache.get(cacheKey);
    const result = formatJson(source);
    if (!result.lines) result.rows = source.split(/\r?\n/);
    if (cacheKey) formatCache.set(cacheKey, result);
    return result;
  }

  // Draws a body into `well`, a chunk of lines at a time as it nears the screen.
  function drawCode(well, result, scroller) {
    const json = !!result.lines;
    const rows = json ? result.lines : result.rows;
    const draw = json ? lineHtml : plainLineHtml;
    well.classList.toggle("plain", !json);
    const chunkHtml = (from) => {
      let h = "";
      for (let k = from; k < Math.min(rows.length, from + CHUNK); k++) h += draw(rows[k]);
      return h;
    };
    if (rows.length <= BODY_LINES_AT_ONCE) {
      let h = "";
      for (let k = 0; k < rows.length; k += CHUNK) h += chunkHtml(k);
      well.innerHTML = h;
      return;
    }
    let h = chunkHtml(0) + chunkHtml(CHUNK);
    for (let k = CHUNK * 2; k < rows.length; k += CHUNK) {
      const count = Math.min(CHUNK, rows.length - k);
      h += `<div class="pending" data-from="${k}" style="height:${count * LINE_PX}px"></div>`;
    }
    well.innerHTML = h;
    const io = new IntersectionObserver(
      (seen) => {
        for (const s of seen) {
          if (!s.isIntersecting) continue;
          const el = s.target;
          io.unobserve(el);
          const div = document.createElement("div");
          div.innerHTML = chunkHtml(Number(el.dataset.from));
          el.replaceWith(...div.childNodes);
        }
      },
      { root: scroller, rootMargin: "1600px 0px" },
    );
    well.querySelectorAll(".pending").forEach((el) => io.observe(el));
    well._io = io;
  }

  // A code well with its heading, notes and Copy. `source` is shown formatted when it is JSON.
  function codeSection(title, meta, source, opts = {}) {
    const sec = document.createElement("div");
    sec.className = "sec";
    sec.innerHTML = `<h3>${esc(title)}${meta ? ` <span class="m">${esc(meta)}</span>` : ""}<button class="copy" type="button">Copy</button></h3><div class="well${opts.inline ? " inline" : ""}"></div>`;
    const well = sec.querySelector(".well");
    const notes = [];
    const finish = (result) => {
      well.classList.remove("loading");
      drawCode(well, result, opts.scroller || null);
      if (opts.truncated) notes.push(opts.truncated);
      else if (result.note) notes.push(result.note);
      if (opts.note) notes.push(opts.note);
      for (const n of notes) well.insertAdjacentHTML("afterend", `<p class="note">${esc(n)}</p>`);
      sec.querySelector(".copy").onclick = (e) => copyText(e.currentTarget, result.lines ? plainText(result.lines) : source);
    };
    if (source.length < 16384 || (opts.cacheKey && formatCache.has(opts.cacheKey))) finish(formatted(opts.cacheKey, source));
    else {
      // Big bodies paint the page first, then format.
      well.classList.add("loading");
      setTimeout(() => {
        if (sec.isConnected) finish(formatted(opts.cacheKey, source));
      }, 30);
    }
    return sec;
  }

  // ---------- State ----------

  let session = null;
  const ui = { tab: null, net: { filter: "all", query: "", side: 0 }, selected: {} };
  const TABS = [
    { id: "network", label: "Network" },
    { id: "events", label: "Events" },
    { id: "crashes", label: "Crashes" },
    { id: "webview", label: "WebView" },
    { id: "flags", label: "Flags and mocks" },
    { id: "launch", label: "Launch" },
    { id: "appdata", label: "App data" },
    { id: "screenshot", label: "Screenshot" },
  ];

  function present(s) {
    const tabs = [];
    if (s.calls && s.calls.length) tabs.push({ id: "network", count: s.calls.length, bad: s.calls.filter(isFailure).length });
    if (s.events && s.events.length) tabs.push({ id: "events", count: s.events.length });
    const shown = (s.crashes || []).filter((r) => r.kind !== "breadcrumb");
    if (shown.length) tabs.push({ id: "crashes", count: shown.length, bad: shown.filter((r) => r.kind !== "diagnostic").length ? shown.length : 0 });
    if (s.visits && s.visits.length) tabs.push({ id: "webview", count: s.visits.length });
    if ((s.flags && Object.keys(s.flags).length) || (s.rules && s.rules.length)) tabs.push({ id: "flags" });
    if (s.launch && s.launch.length) tabs.push({ id: "launch" });
    if (s.appData) tabs.push({ id: "appdata", count: s.appData.broken ? undefined : appEntries(s.appData).length });
    if (s.screenshot) tabs.push({ id: "screenshot" });
    return tabs;
  }

  function show(s) {
    if (session && session.screenshot) URL.revokeObjectURL(session.screenshot);
    formatCache.clear();
    session = s;
    setZone(s.manifest && s.manifest.device && s.manifest.device.timeZone);
    s.calls = s.har ? toCalls(s.har) : [];
    s.callByKey = new Map(s.calls.map((c) => [c.key, c]));
    s.events = (s.events || []).filter(isObj).sort((a, b) => (b.timestamp || 0) - (a.timestamp || 0));
    s.crashes = (s.crashes || []).sort((a, b) => (a.timestamp || 0) - (b.timestamp || 0));
    s.tabs = present(s);
    ui.selected = {};
    ui.net = { filter: "all", query: "", side: 0 };
    ui.evQuery = "";

    document.body.classList.add("loaded");
    $("landing").hidden = true;
    $("session").hidden = false;
    $("open-another").hidden = false;
    $("crumb").textContent = s.fileName || "Session viewer";
    hideError();
    if (s.problems.length) banner(`Some parts couldn't be read: ${s.problems.join("; ")}.`);
    renderHead(s);
    renderTabs(s);
    route();
  }

  function renderHead(s) {
    const m = s.manifest;
    const head = $("head");
    if (!m) {
      const creator = s.har.creator || {};
      document.title = `${s.fileName || "HAR"} · Bugeye`;
      head.innerHTML = `<div class="who"><h1>${esc(s.fileName || "HAR file")}</h1><p class="meta">HAR ${esc(s.har.version || "")}${creator.name ? ` · from ${esc(creator.name)} ${esc(creator.version || "")}` : ""} · ${plural(s.calls.length, "call")}</p></div>`;
      return;
    }
    const app = isObj(m.app) ? m.app : {};
    const device = isObj(m.device) ? m.device : {};
    const name = app.name || app.id || "App";
    document.title = `${name} session · Bugeye`;
    const version = [app.version, app.build && `(${app.build})`].filter(Boolean).join(" ");
    const platform = device.platform === "ios" ? "iOS" : device.platform === "android" ? "Android" : device.platform || "";
    const meta = [
      [platform, device.osVersion].filter(Boolean).join(" "),
      device.model,
      device.locale,
      `Shared ${fmt("date", m.createdAt)}${zone ? ` ${zone}` : ""}`,
    ].filter(Boolean);
    const masked = m.masked !== false;
    const badge = masked
      ? `<span class="pill" title="Secrets in network calls, events and mock rules were replaced with ${MASK}.">Masked</span>`
      : `<span class="pill warn" title="This session includes secrets. Share it with care.">Not masked</span>`;
    head.innerHTML = `<div class="who"><h1>${esc(name)}${version ? `<small>${esc(version)}</small>` : ""}${badge}</h1>
      <p class="meta">${meta.map(esc).join(" · ")}</p>
      ${m.notes ? `<p class="notes">${esc(m.notes)}</p>` : ""}</div>`;
  }

  function renderTabs(s) {
    const nav = $("tabs");
    const views = $("views");
    views.innerHTML = "";
    if (!s.tabs.length) {
      nav.hidden = true;
      views.innerHTML = `<div class="empty"><b>Nothing was recorded</b>This session has no calls, events, crashes or other data.</div>`;
      return;
    }
    nav.hidden = false;
    nav.innerHTML = s.tabs
      .map((t) => {
        const label = TABS.find((x) => x.id === t.id).label;
        const n = t.count != null ? `<span class="n${t.bad && t.id === "crashes" ? " bad" : ""}">${t.count.toLocaleString("en-US")}</span>` : "";
        return `<button type="button" role="tab" id="tab-${t.id}" aria-controls="view-${t.id}" data-tab="${t.id}" aria-selected="false" tabindex="-1">${esc(label)}${n}</button>`;
      })
      .join("");
  }

  // ---------- Routing: #tab or #tab/<id> ----------

  function route() {
    if (!session || !session.tabs.length) return;
    const [tab, id = "", part = ""] = decodeURIComponent(location.hash.slice(1)).split("/");
    if (tab === "network" && PARTS.includes(part)) ui.net.side = PARTS.indexOf(part);
    const known = session.tabs.find((t) => t.id === tab);
    select(known ? tab : session.tabs[0].id, known ? id : "");
  }

  function go(tab, id, replace) {
    const hash = `#${tab}${id ? `/${encodeURIComponent(id)}` : ""}`;
    if (location.hash === hash) return route();
    if (replace) {
      history.replaceState(null, "", hash);
      route();
    } else location.hash = hash;
  }

  function select(tab, id) {
    const first = ui.tab !== tab;
    ui.tab = tab;
    for (const b of $("tabs").querySelectorAll("button")) {
      const on = b.dataset.tab === tab;
      b.setAttribute("aria-selected", on);
      b.tabIndex = on ? 0 : -1;
    }
    let view = $(`view-${tab}`);
    if (!view) {
      view = document.createElement("div");
      view.id = `view-${tab}`;
      view.setAttribute("role", "tabpanel");
      view.setAttribute("aria-labelledby", `tab-${tab}`);
      $("views").append(view);
      RENDER[tab](view);
    }
    for (const v of $("views").children) v.hidden = v !== view;
    if (view._select) view._select(id, first);
  }

  // ---------- Master and detail ----------

  function splitView(view, { tools, emptyText, items, rowHtml, keyOf, detail, groupOf }) {
    view.className = "view split";
    view.innerHTML = `<div class="list" tabindex="-1">${tools || ""}<div class="rows" role="list"></div></div><div class="detail" tabindex="-1"></div>`;
    const list = view.querySelector(".list");
    const rowsEl = view.querySelector(".rows");
    const pane = view.querySelector(".detail");
    let current = null;
    let shown = [];

    const fill = () => {
      shown = items();
      if (!shown.length) {
        rowsEl.innerHTML = `<div class="empty">${esc(emptyText)}</div>`;
        return;
      }
      let h = "";
      let group = null;
      for (const item of shown) {
        if (groupOf) {
          const g = groupOf(item);
          if (g !== group) h += `<div class="group" role="presentation">${esc(g)}</div>`;
          group = g;
        }
        h += rowHtml(item, keyOf(item) === current);
      }
      rowsEl.innerHTML = h;
    };

    const open = (key, first) => {
      const all = items(true);
      let item = key ? all.find((x) => keyOf(x) === key) : null;
      const narrow = matchMedia("(max-width: 820px)").matches;
      if (!item && !narrow) item = shown[0] || all[0];
      if (first || !rowsEl.childElementCount) fill();
      current = item ? keyOf(item) : null;
      ui.selected[ui.tab] = current;
      for (const r of rowsEl.querySelectorAll("[data-key]")) r.setAttribute("aria-current", r.dataset.key === current);
      view.classList.toggle("open", !!(key && item));
      document.body.classList.toggle("detail-open", !!(key && item));
      pane.innerHTML = "";
      if (item) {
        pane.scrollTop = 0;
        pane.insertAdjacentHTML("afterbegin", `<a class="backlink" href="#${ui.tab}">‹ Back</a>`);
        detail(pane, item);
        const row = rowsEl.querySelector(`[data-key="${CSS.escape(current)}"]`);
        if (row && !narrow) row.scrollIntoView({ block: "nearest" });
      }
    };
    view._select = open;
    view._refill = () => {
      fill();
      for (const r of rowsEl.querySelectorAll("[data-key]")) r.setAttribute("aria-current", r.dataset.key === current);
    };

    list.addEventListener("keydown", (e) => {
      const rows = [...rowsEl.querySelectorAll("[data-key]")];
      if (!rows.length) return;
      const step = { ArrowDown: 1, ArrowUp: -1, j: 1, k: -1 }[e.key];
      if (!step || (e.target.tagName === "INPUT" && (e.key === "j" || e.key === "k"))) return;
      e.preventDefault();
      const at = rows.findIndex((r) => r.dataset.key === current);
      const next = rows[Math.max(0, Math.min(rows.length - 1, at + step))];
      next.focus();
      go(ui.tab, next.dataset.key, true);
    });
  }

  // ---------- Network ----------

  const PARTS = ["overview", "request", "response"];

  function renderNetwork(view) {
    const tools = `<div class="tools"><input class="search" type="search" placeholder="Search URL, method or status" aria-label="Search calls" spellcheck="false">
      <div class="chips" role="group" aria-label="Filter">${["All", "Failed", "Slow", "Mocked"].map((f) => `<button class="chip" type="button" data-f="${f.toLowerCase()}" aria-pressed="${f === "All"}">${f}</button>`).join("")}</div></div>`;
    const matches = (c) => {
      const f = ui.net.filter;
      if (f === "failed" && !isFailure(c)) return false;
      if (f === "slow" && !(c.duration >= SLOW_MS)) return false;
      if (f === "mocked" && !c.mock) return false;
      const q = ui.net.query.trim().toLowerCase();
      return !q || c.url.toLowerCase().includes(q) || c.method.toLowerCase().includes(q) || String(c.status) === q;
    };
    splitView(view, {
      tools,
      emptyText: "No calls match.",
      items: (all) => (all ? session.calls : session.calls.filter(matches)),
      keyOf: (c) => c.key,
      groupOf: (c) => (c.started != null ? fmt("minute", c.started) : ""),
      rowHtml: (c, on) => {
        const bits = [c.method, c.state === "inFlight" ? "In flight" : fmtDuration(c.duration)];
        if (c.resBody.bytes > 0) bits.push(fmtSize(c.resBody.bytes));
        if (hopLabel(c)) bits.push(hopLabel(c));
        if (c.mock) bits.push(c.mock.action === "passthrough" ? "Rule matched" : "Mocked");
        return `<a class="row" role="listitem" href="#network/${encodeURIComponent(c.key)}" data-key="${esc(c.key)}" aria-current="${on}">${tileHtml(c)}<span><div class="t">${esc(c.path)}</div><div class="s">${esc(bits.join(" · "))}</div></span></a>`;
      },
      detail: callDetail,
    });
    const search = view.querySelector(".search");
    let timer;
    search.addEventListener("input", () => {
      clearTimeout(timer);
      timer = setTimeout(() => {
        ui.net.query = search.value;
        view._refill();
      }, 80);
    });
    search.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && search.value) {
        search.value = "";
        ui.net.query = "";
        view._refill();
      }
    });
    for (const chip of view.querySelectorAll(".chip")) {
      chip.addEventListener("click", () => {
        ui.net.filter = chip.dataset.f;
        for (const c of view.querySelectorAll(".chip")) c.setAttribute("aria-pressed", c === chip);
        view._refill();
      });
    }
  }

  function callDetail(pane, c) {
    const masked = !session.manifest || session.manifest.masked !== false;
    const head = document.createElement("div");
    const size = c.resBody.bytes;
    head.innerHTML = `<div class="dhead">${tileHtml(c, true)}<div class="who"><h2>${esc(statusTitle(c))}</h2><div class="s">${esc(c.method)} · ${esc(c.host)}</div></div></div>
      <p class="url">${esc(c.url)}</p>
      <div class="stats"><div><b>${c.state === "inFlight" ? "In flight" : esc(fmtDuration(c.duration))}</b><span>Duration</span></div><div><b>${esc(c.state === "inFlight" ? "—" : fmtSize(size))}</b><span>Size</span></div><div><b>${esc(fmt("clock", c.started))}</b><span>Time</span></div></div>
      <div class="actions"><button class="copy" type="button" data-copy="curl">Copy as cURL</button><button class="copy" type="button" data-copy="url">Copy URL</button></div>`;
    head.querySelector('[data-copy="curl"]').onclick = (e) => copyText(e.currentTarget, curl(c, masked));
    head.querySelector('[data-copy="url"]').onclick = (e) => copyText(e.currentTarget, c.url);
    pane.append(head);

    if (c.mock) {
      const rule = c.mock.ruleName || "unnamed";
      const msg = {
        respond: `Served by mock rule “${rule}”. It never reached the network.`,
        fail: `Failed by mock rule “${rule}”. It never reached the network.`,
        passthrough: `Matched mock rule “${rule}”, which let it through to the network.`,
      }[c.mock.action] || `Matched mock rule “${rule}”.`;
      const delay = c.mock.delayMs > 0 ? ` Delayed ${fmtDuration(c.mock.delayMs)} first.` : "";
      pane.insertAdjacentHTML("beforeend", `<div class="callout accent"><div><b>${c.mock.action === "passthrough" ? "Matched a mock rule" : "Mocked"}</b><span>${esc(msg + delay)}</span></div></div>`);
    }
    if (c.error) pane.insertAdjacentHTML("beforeend", `<div class="callout bad"><div><b>The call threw</b><span>${esc(c.error)}</span></div></div>`);
    if (c.hop) pane.insertAdjacentHTML("beforeend", `<div class="callout info"><div><b>${esc(hopLabel(c))}</b><span>${esc(hopMessage(c))}</span></div></div>`);

    const seg = document.createElement("div");
    seg.className = "seg";
    seg.setAttribute("role", "tablist");
    seg.setAttribute("aria-label", "Call parts");
    seg.innerHTML = ["Overview", "Request", "Response"].map((l, i) => `<button type="button" role="tab" aria-selected="${i === ui.net.side}" tabindex="${i === ui.net.side ? 0 : -1}">${l}</button>`).join("");
    const body = document.createElement("div");
    pane.append(seg, body);
    const draw = () => {
      body.innerHTML = "";
      [...seg.children].forEach((b, i) => {
        b.setAttribute("aria-selected", i === ui.net.side);
        b.tabIndex = i === ui.net.side ? 0 : -1;
      });
      if (ui.net.side === 0) overview(body, c);
      else if (ui.net.side === 1) {
        if (c.query.length) body.append(kvSection("Query", c.query));
        body.append(bodySection("Request body", c.reqBody, `${c.key}:req`, pane));
        body.append(kvSection("Request headers", c.reqHeaders, "No headers"));
      } else {
        if (c.state === "inFlight" || c.state === "failed") {
          body.insertAdjacentHTML("beforeend", `<div class="sec"><p class="quiet">${c.state === "inFlight" ? "No response yet: the call was still in flight when the session was shared." : "No response: the call failed before one arrived."}</p></div>`);
          return;
        }
        body.append(bodySection("Response body", c.resBody, `${c.key}:res`, pane));
        body.append(kvSection("Response headers", c.resHeaders, "No headers"));
      }
    };
    [...seg.children].forEach((b, i) => {
      b.onclick = () => {
        ui.net.side = i;
        history.replaceState(null, "", `#network/${encodeURIComponent(c.key)}/${PARTS[i]}`);
        draw();
      };
      b.onkeydown = (e) => {
        const step = { ArrowRight: 1, ArrowLeft: -1 }[e.key];
        if (!step) return;
        ui.net.side = (i + step + 3) % 3;
        draw();
        seg.children[ui.net.side].focus();
      };
    });
    draw();
  }

  function overview(box, c) {
    if (c.state !== "inFlight" && c.duration != null) {
      const wait = c.wait != null && c.wait >= 0 ? Math.min(c.wait, c.duration) : c.duration;
      const receive = Math.max(0, c.duration - wait);
      const total = Math.max(1, c.duration);
      box.insertAdjacentHTML("beforeend", `<div class="sec timing"><h3>Timing</h3>
        <div class="bar" role="img" aria-label="Waiting ${fmtDuration(wait)}, receiving ${fmtDuration(receive)}"><i class="w" style="width:${(wait / total) * 100}%"></i><i class="r" style="width:${(receive / total) * 100}%"></i></div>
        <div class="legend"><span><i style="background:var(--accent-mid)"></i>Waiting <b>${fmtDuration(wait)}</b></span><span><i style="background:var(--accent)"></i>Receiving <b>${fmtDuration(receive)}</b></span><span>Total <b>${fmtDuration(c.duration)}</b></span></div></div>`);
    }
    if (c.chain && c.chain.length > 1) {
      const sec = document.createElement("div");
      sec.className = "sec";
      sec.innerHTML = `<h3>Redirects and retries <span class="m">${plural(c.chain.length - 1, "hop")}</span></h3><ol class="chain">${c.chain
        .map((x) => `<li><a href="#network/${encodeURIComponent(x.key)}" aria-current="${x === c}">${tileHtml(x)}<span class="u">${esc(x.method)} ${esc(x.path + x.query)}</span><span class="l">${esc(hopLabel(x) || "Final")}</span></a></li>`)
        .join("")}</ol>`;
      box.append(sec);
    }
    const facts = [
      ["Started", fmt("full", c.started)],
      ["Method", c.method],
      ["Host", c.host],
      ["Time to headers", c.state === "inFlight" ? "—" : fmtDuration(c.wait)],
      ["Request body", describeBody(c.reqBody)],
      ["Response body", c.state === "completed" ? describeBody(c.resBody) : "—"],
    ];
    const type = header(c.resHeaders, "content-type");
    if (type) facts.push(["Content type", type]);
    if (c.mock) facts.push(["Mock rule", `${c.mock.ruleName || "unnamed"} · ${c.mock.action}${c.mock.delayMs ? ` · +${fmtDuration(c.mock.delayMs)}` : ""}`]);
    const sec = document.createElement("div");
    sec.className = "sec";
    sec.innerHTML = `<h3>Details</h3><dl class="kv">${facts.map(([k, v]) => `<dt>${esc(k)}</dt><dd class="plain">${esc(v)}</dd>`).join("")}</dl>`;
    box.append(sec);
  }

  function describeBody(b) {
    switch (b.state) {
      case "absent": return "None";
      case "pending": return "Not available yet";
      case "captured": return fmtSize(b.bytes);
      case "truncated": return `${fmtSize(b.bytes)}, truncated`;
      case "incomplete": return `Incomplete${b.reason ? `: ${b.reason}` : ""}`;
      case "binary": return `Binary, ${fmtSize(b.bytes)}`;
      case "tooLarge": return `Too large to capture, ${fmtSize(b.bytes)}`;
      case "notReadable": return `Not readable${b.reason ? `: ${b.reason}` : ""}`;
      default: return b.state;
    }
  }

  function kvSection(title, pairs, emptyText) {
    const sec = document.createElement("div");
    sec.className = "sec";
    const list = (pairs || []).filter(isObj);
    if (!list.length) {
      sec.innerHTML = `<h3>${esc(title)}</h3><p class="quiet">${esc(emptyText || "None")}</p>`;
      return sec;
    }
    sec.innerHTML = `<h3>${esc(title)} <span class="m">${list.length}</span><button class="copy" type="button">Copy</button></h3><dl class="kv">${list.map((h) => `<dt>${esc(h.name)}</dt><dd>${esc(h.value ?? "")}</dd>`).join("")}</dl>`;
    sec.querySelector(".copy").onclick = (e) => copyText(e.currentTarget, list.map((h) => `${h.name}: ${h.value ?? ""}`).join("\n"));
    return sec;
  }

  function bodySection(title, b, key, scroller) {
    const meta = [b.mime, b.bytes > 0 ? fmtSize(b.bytes) : ""].filter(Boolean).join(" · ");
    const sec = document.createElement("div");
    sec.className = "sec";
    const say = (text) => {
      sec.innerHTML = `<h3>${esc(title)}${meta ? ` <span class="m">${esc(meta)}</span>` : ""}</h3><p class="quiet">${esc(text)}</p>`;
      return sec;
    };
    if (b.text == null || b.state === "absent" || b.state === "tooLarge" || b.state === "notReadable" || b.state === "pending") {
      return say(
        {
          absent: "No body.",
          pending: "The body wasn't available yet.",
          tooLarge: `Too large to capture (${fmtSize(b.bytes)}). Bugeye keeps bodies up to 1 MB.`,
          notReadable: `The body couldn't be read${b.reason ? `: ${b.reason}` : ""}.`,
          binary: `Binary, ${fmtSize(b.bytes)}. Its bytes weren't kept${b.reason ? `: ${b.reason}` : ""}.`,
        }[b.state] || describeBody(b),
      );
    }
    if (b.base64) {
      say(`Binary, ${fmtSize(b.bytes)}.`);
      if (/^image\//i.test(b.mime) && /^[A-Za-z0-9+/=\s]*$/.test(b.text)) {
        const img = document.createElement("img");
        img.className = "preview";
        img.alt = "Body preview";
        img.src = `data:${b.mime.split(";")[0]};base64,${b.text.replace(/\s/g, "")}`;
        img.onerror = () => img.remove();
        sec.append(img);
      }
      return sec;
    }
    const truncated = b.state === "truncated"
      ? `Truncated: the first part of ${b.bytes != null ? fmtSize(b.bytes) : "the body"} was kept.`
      : b.state === "incomplete" ? `Incomplete: the stream failed mid-read${b.reason ? ` (${b.reason})` : ""}.` : b.text.endsWith(" …[truncated]") ? "Truncated." : "";
    return codeSection(title, meta, b.text, { cacheKey: key, scroller, truncated });
  }

  // ---------- Events ----------

  function deliveryTone(e) {
    const d = Array.isArray(e.deliveries) ? e.deliveries : [];
    if (d.some((x) => x.status === "notSent")) return "warn";
    if (d.some((x) => x.status === "sentWithChanges")) return "warn";
    return "";
  }
  const eventKey = (e) => String(e.id || `${e.timestamp}-${e.name}`).toLowerCase();

  function renderEvents(view) {
    splitView(view, {
      tools: `<div class="tools"><input class="search" type="search" placeholder="Search events" aria-label="Search events" spellcheck="false"></div>`,
      emptyText: "No events match.",
      items: (all) => {
        const q = (ui.evQuery || "").trim().toLowerCase();
        return all || !q ? session.events : session.events.filter((e) => String(e.name).toLowerCase().includes(q) || String(e.category || "").toLowerCase().includes(q));
      },
      keyOf: eventKey,
      rowHtml: (e, on) => {
        const sub = [e.category, e.source && e.source !== "app" ? e.source : null, deliverySummary(e)].filter(Boolean).join(" · ");
        return `<a class="erow ${deliveryTone(e)}" role="listitem" href="#events/${encodeURIComponent(eventKey(e))}" data-key="${esc(eventKey(e))}" aria-current="${on}"><span class="time">${esc(fmt("clock", e.timestamp))}</span><span class="rail" aria-hidden="true"></span><span><div class="t">${esc(e.name)}</div><div class="s">${esc(sub || "No destinations")}</div></span></a>`;
      },
      detail: eventDetail,
    });
    const search = view.querySelector(".search");
    let timer;
    search.addEventListener("input", () => {
      clearTimeout(timer);
      timer = setTimeout(() => {
        ui.evQuery = search.value;
        view._refill();
      }, 80);
    });
  }

  function deliverySummary(e) {
    const d = Array.isArray(e.deliveries) ? e.deliveries : [];
    if (!d.length) return "";
    const off = d.filter((x) => x.status === "notSent").length;
    const changed = d.filter((x) => x.status === "sentWithChanges").length;
    if (off) return `Not sent to ${off} of ${d.length}`;
    if (changed) return `Changed for ${changed} of ${d.length}`;
    return `Sent to ${d.length === 1 ? d[0].destination : plural(d.length, "destination")}`;
  }

  function eventDetail(pane, e) {
    const sub = [fmt("full", e.timestamp), e.category, e.source].filter(Boolean).join(" · ");
    pane.insertAdjacentHTML("beforeend", `<div class="dhead"><div class="who"><h2>${esc(e.name)}</h2><div class="s">${esc(sub)}</div></div></div>`);
    const props = isObj(e.properties) ? e.properties : {};
    if (Object.keys(props).length) pane.append(codeSection("Properties", plural(Object.keys(props).length, "property", "properties"), JSON.stringify(sorted(props))));
    else pane.insertAdjacentHTML("beforeend", `<div class="sec"><h3>Properties</h3><p class="quiet">No properties.</p></div>`);

    const deliveries = (Array.isArray(e.deliveries) ? e.deliveries : []).filter(isObj);
    if (deliveries.length) {
      const sec = document.createElement("div");
      sec.className = "sec";
      sec.innerHTML = `<h3>Destinations</h3>`;
      for (const d of deliveries) {
        const card = document.createElement("div");
        card.className = "card";
        const pill = { sent: ["ok", "Sent"], sentWithChanges: ["warn", "Sent with changes"], notSent: ["bad", "Not sent"] }[d.status] || ["", d.status];
        const lines = [];
        if (d.sentName && d.sentName !== e.name) lines.push(`Sent as <code>${esc(d.sentName)}</code>`);
        if (Array.isArray(d.droppedKeys) && d.droppedKeys.length) lines.push(`Dropped ${d.droppedKeys.map((k) => `<code>${esc(k)}</code>`).join(", ")}`);
        for (const n of Array.isArray(d.notes) ? d.notes : []) lines.push(esc(n));
        card.innerHTML = `<h3>${esc(d.destination)} <span class="pill ${pill[0]}">${esc(pill[1])}</span></h3>${lines.map((l) => `<p class="sub">${l}</p>`).join("")}`;
        if (isObj(d.sentProperties)) card.append(codeSection("Sent properties", "", JSON.stringify(sorted(d.sentProperties)), { inline: true }));
        sec.append(card);
      }
      pane.append(sec);
    }
    if (isObj(e.meta) && Object.keys(e.meta).length) pane.append(codeSection("SDK details", "", JSON.stringify(sorted(e.meta))));
  }

  // ---------- Crashes ----------

  const crashKey = (r) => String(r.id || `${r.timestamp}-${r.type}`).toLowerCase();
  function crashLabel(r) {
    if (r.details && r.details.outcome === "suppressed") return "Suppressed";
    switch (r.kind) {
      case "uncaught":
      case "crash": return "Crashed the app";
      case "handledError": return "Handled";
      case "hang": {
        const ms = Number(r.details && r.details["duration-ms"]);
        return Number.isFinite(ms) ? `Freeze · ${fmtDuration(ms)}` : "Freeze";
      }
      case "abnormalExit": return "Abnormal exit";
      case "diagnostic": return "Diagnostic";
      default: return r.kind;
    }
  }
  const crashTitle = (r) => (r.kind === "hang" ? "Main thread froze" : r.type || "Error");
  const crashTile = (r, big) => {
    const t = r.kind === "hang" ? "warn" : r.kind === "diagnostic" ? "" : "bad";
    return `<span class="tile${big ? " big" : ""} ${t}">${r.kind === "hang" ? ICONS.freeze : ICONS.error}</span>`;
  };

  function renderCrashes(view) {
    splitView(view, {
      emptyText: "Nothing here.",
      items: () => session.crashes.filter((r) => r.kind !== "breadcrumb").slice().reverse(),
      keyOf: crashKey,
      rowHtml: (r, on) =>
        `<a class="row" role="listitem" href="#crashes/${encodeURIComponent(crashKey(r))}" data-key="${esc(crashKey(r))}" aria-current="${on}">${crashTile(r)}<span><div class="t">${esc(crashTitle(r))}</div><div class="s">${esc(`${crashLabel(r)} · ${fmt("clock", r.timestamp)}`)}</div></span></a>`,
      detail: crashDetail,
    });
  }

  function crashDetail(pane, r) {
    pane.insertAdjacentHTML("beforeend", `<div class="dhead">${crashTile(r, true)}<div class="who"><h2>${esc(crashTitle(r))}</h2><div class="s">${esc(`${crashLabel(r)} · ${fmt("full", r.timestamp)}`)}</div></div></div>`);
    if (r.message) pane.insertAdjacentHTML("beforeend", `<div class="callout ${r.kind === "hang" ? "" : "bad"}"><div><b>${esc(r.message)}</b></div></div>`);
    const facts = [];
    if (r.thread) facts.push(["Thread", r.thread]);
    if (isObj(r.details)) for (const [k, v] of Object.entries(r.details)) facts.push([k, String(v)]);
    if (facts.length) {
      pane.insertAdjacentHTML("beforeend", `<div class="sec"><h3>Details</h3><dl class="kv">${facts.map(([k, v]) => `<dt>${esc(k)}</dt><dd>${esc(v)}</dd>`).join("")}</dl></div>`);
    }
    if (r.stackTrace) pane.append(stackSection(r.stackTrace));
    const before = session.crashes.filter((x) => x.kind === "breadcrumb" && x.timestamp <= r.timestamp).slice(-20);
    const sec = document.createElement("div");
    sec.className = "sec";
    sec.innerHTML = `<h3>Breadcrumbs <span class="m">${before.length ? "before this, oldest first" : ""}</span></h3>${before.length
      ? `<ul class="lines">${before.map((b) => `<li><span class="pill">${esc(b.type || "note")}</span><span>${esc(b.message || "")}${isObj(b.details) ? ` <span class="quiet">${esc(Object.entries(b.details).map(([k, v]) => `${k}: ${v}`).join(", "))}</span>` : ""}</span><span class="when">${esc(relative(b.timestamp - r.timestamp))}</span></li>`).join("")}</ul>`
      : `<p class="quiet">No breadcrumbs before this.</p>`}`;
    pane.append(sec);
  }
  const relative = (ms) => (ms === 0 ? "at the same time" : `${ms < 0 ? "−" : "+"}${fmtDuration(Math.abs(ms))}`);

  function stackSection(trace) {
    const sec = document.createElement("div");
    sec.className = "sec";
    sec.innerHTML = `<h3>Stack trace<button class="copy" type="button">Copy</button></h3><div class="well plain stack"></div>`;
    const app = session.manifest && session.manifest.app ? [session.manifest.app.id, session.manifest.app.name].filter(Boolean) : [];
    const lines = trace.split(/\r?\n/);
    const appLine = (l) => app.some((a) => a.length > 2 && l.includes(a));
    sec.querySelector(".well").innerHTML = lines
      .map((l) => `<div class="ln${/^\s*Caused by:/.test(l) ? " cause" : appLine(l) || !/^\s*(at |\d+\s)/.test(l) ? " app" : ""}">${esc(l) || " "}</div>`)
      .join("");
    sec.querySelector(".copy").onclick = (e) => copyText(e.currentTarget, trace);
    return sec;
  }

  // ---------- Pages ----------

  function page(view, html) {
    view.className = "view page";
    view.innerHTML = `<div class="page-in">${html}</div>`;
    view._select = () => document.body.classList.remove("detail-open");
    return view.firstElementChild;
  }

  const PHASES = { started: "Started", committed: "Committed", finished: "Finished", redirected: "Redirected", blocked: "Blocked", historyUpdated: "History updated", openedExternally: "Opened externally" };

  function renderWebView(view) {
    const visits = session.visits.filter(isObj).slice().sort((a, b) => (b.startedAt || 0) - (a.startedAt || 0));
    const box = page(view, `<h2>Web views</h2><p class="note">${plural(visits.length, "page load")}, newest first. Web trails are always masked, and auth tokens and load payloads are never shared.</p>`);
    for (const v of visits) {
      const navs = (Array.isArray(v.navigations) ? v.navigations : []).filter(isObj);
      const storage = (Array.isArray(v.storage) ? v.storage : []).filter(isObj);
      const current = navs.length ? navs[navs.length - 1].url : v.requestedUrl;
      const title = v.title || parseUrl(current || "").host || "Web view";
      const card = document.createElement("div");
      card.className = "card";
      const attrs = isObj(v.attributes) ? Object.entries(v.attributes) : [];
      card.innerHTML = `<h3>${esc(title)} <span class="m">${esc(fmt("clock", v.startedAt))}</span></h3>
        <p class="url">${esc(current || "")}</p>
        ${current !== v.requestedUrl ? `<p class="note">Opened as <span class="mono">${esc(v.requestedUrl)}</span></p>` : ""}
        ${attrs.length ? `<div class="tags">${attrs.map(([k, val]) => `<span class="pill">${esc(k)}: ${esc(val)}</span>`).join("")}</div>` : ""}
        ${navs.length ? `<div class="sec"><h3>Navigation <span class="m">${navs.length}</span></h3><ul class="lines">${navs.map((n) => `<li><span class="pill${n.phase === "blocked" ? " bad" : n.phase === "finished" ? " ok" : ""}">${esc(PHASES[n.phase] || n.phase)}</span><span class="mono">${esc(n.url)}</span><span class="when">${esc(relative(n.timestamp - v.startedAt))}</span></li>`).join("")}</ul></div>` : ""}
        ${storage.length ? `<div class="sec"><h3>localStorage <span class="m">${storage.length}</span></h3><ul class="lines">${storage.map((s) => `<li><span class="pill">${esc(s.op)}</span><span class="mono">${esc(s.op === "clear" ? "everything" : s.key)}${s.op === "set" ? ` = ${esc(s.value ?? "")}` : ""}</span><span class="when">${esc(relative(s.timestamp - v.startedAt))}</span></li>`).join("")}</ul></div>` : ""}`;
      box.append(card);
    }
  }

  function ruleMatch(r) {
    const m = isObj(r.match) ? r.match : {};
    const url = isObj(m.url) ? m.url : {};
    const bits = [`${m.method || "Any method"} · URL ${url.type || "contains"} ${url.value || ""}`];
    for (const q of Array.isArray(m.query) ? m.query : []) bits.push(`query ${q.name}${q.value != null ? ` = ${q.value}` : ""}`);
    for (const h of Array.isArray(m.headers) ? m.headers : []) bits.push(`header ${h.name}${h.value != null ? ` = ${h.value}` : ""}`);
    if (r.delayMs > 0) bits.push(`+${fmtDuration(Math.min(r.delayMs, 60000))} delay`);
    return bits.join(" · ");
  }
  function ruleAction(r) {
    const a = isObj(r.action) ? r.action : {};
    if (a.type === "respond") return `Respond ${a.status ?? ""}`;
    if (a.type === "fail") return `Fail · ${a.error === "custom" ? a.message || "custom" : a.error}`;
    if (a.type === "passthrough") return "Let through";
    return a.type || "Unknown";
  }

  function renderFlags(view) {
    const box = page(view, "");
    const flags = session.flags && Object.entries(session.flags);
    if (flags && flags.length) {
      box.insertAdjacentHTML("beforeend", `<h2>Flags</h2><p class="note">Flags switched on the device. Flags left at their default aren't in a session.</p>
        <div class="card"><ul class="lines">${flags.map(([k, v]) => `<li><span class="mono">${esc(k)}</span><span></span><span class="pill ${v === true ? "ok" : ""}">${v === true ? "On" : v === false ? "Off" : esc(String(v))}</span></li>`).join("")}</ul></div>`);
    }
    const rules = (session.rules || []).filter(isObj);
    if (rules.length) {
      box.insertAdjacentHTML("beforeend", `<h2${flags && flags.length ? ' style="margin-top:36px"' : ""}>Mock rules</h2><p class="note">In list order: the first enabled rule that matches a call wins.</p>`);
      const card = document.createElement("div");
      card.className = "card";
      for (const r of rules) {
        const d = document.createElement("details");
        d.className = "rule";
        const on = r.enabled !== false;
        d.innerHTML = `<summary><span class="${on ? "on" : "off"}" title="${on ? "On" : "Off"}"></span><span><span class="t">${esc(r.name || "Unnamed rule")}</span><span class="s">${esc(ruleMatch(r))}</span></span><span class="pill${on ? "" : " quiet"}">${esc(ruleAction(r))}</span></summary><div class="body"></div>`;
        const body = d.querySelector(".body");
        d.addEventListener("toggle", () => {
          if (!d.open || body.childElementCount) return;
          const a = isObj(r.action) ? r.action : {};
          if (a.type === "respond") {
            body.append(kvSection("Response headers", a.headers, "No headers"));
            let source = typeof a.body === "string" ? a.body : "";
            if (a.bodyEncoding === "base64") {
              try {
                source = new TextDecoder("utf-8", { fatal: true }).decode(Uint8Array.from(atob(source), (ch) => ch.charCodeAt(0)));
              } catch {
                source = null;
              }
            }
            if (source == null) body.insertAdjacentHTML("beforeend", `<div class="sec"><h3>Response body</h3><p class="quiet">Binary body.</p></div>`);
            else if (source) body.append(codeSection("Response body", "", source));
            else body.insertAdjacentHTML("beforeend", `<div class="sec"><h3>Response body</h3><p class="quiet">Empty body.</p></div>`);
          } else if (a.type === "fail") {
            body.insertAdjacentHTML("beforeend", `<p class="quiet">Fails the call with <code>${esc(a.error)}</code>${a.message ? `: ${esc(a.message)}` : ""}.</p>`);
          } else body.insertAdjacentHTML("beforeend", `<p class="quiet">Sends the call to the network${r.delayMs > 0 ? ` after ${fmtDuration(Math.min(r.delayMs, 60000))}` : ""}.</p>`);
        });
        card.append(d);
      }
      box.append(card);
    }
  }

  const METRICS = [["coldStart", "Cold start"], ["warmStart", "Warm start"], ["hotStart", "Hot start"], ["fullyDrawn", "Fully drawn"]];
  function renderLaunch(view) {
    const box = page(view, `<h2>Launch</h2><p class="note">Recent launches, oldest to newest. The last bar is the latest.</p>`);
    const groups = new Map();
    for (const s of session.launch.filter((x) => isObj(x) && Number.isFinite(x.durationMs))) {
      const key = s.metric === "milestone" ? `milestone:${s.name}` : s.metric;
      if (!groups.has(key)) groups.set(key, []);
      groups.get(key).push(s);
    }
    const order = [...groups.keys()].sort((a, b) => {
      const ia = METRICS.findIndex((m) => m[0] === a);
      const ib = METRICS.findIndex((m) => m[0] === b);
      return (ia < 0 ? 99 : ia) - (ib < 0 ? 99 : ib) || a.localeCompare(b);
    });
    const card = document.createElement("div");
    card.className = "card";
    for (const key of order) {
      const samples = groups.get(key).sort((a, b) => (a.timestamp || 0) - (b.timestamp || 0));
      const values = samples.map((s) => s.durationMs).sort((a, b) => a - b);
      const median = values[Math.floor((values.length - 1) / 2)];
      const max = Math.max(...values, 1);
      const label = key.startsWith("milestone:") ? `Milestone: ${humanize(key.slice(10))}` : (METRICS.find((m) => m[0] === key) || [0, key])[1];
      const latest = samples[samples.length - 1];
      card.insertAdjacentHTML("beforeend", `<div class="metric"><span class="name">${esc(label)}</span><span class="sub quiet">${esc(`${plural(samples.length, "launch", "launches")} · median ${fmtDuration(median)}`)}</span>
        <span class="val"><b>${esc(fmtDuration(latest.durationMs))}</b><span>latest${latest.prewarmed ? ", prewarmed" : ""}</span></span>
        <div class="spark" aria-hidden="true">${samples.map((s) => `<i class="${s.prewarmed ? "pre" : ""}" style="height:${Math.max(8, (s.durationMs / max) * 100)}%" title="${esc(fmtDuration(s.durationMs))}"></i>`).join("")}</div></div>`);
    }
    box.append(card);
  }
  const humanize = (s) => String(s).replace(/([a-z])([A-Z])/g, "$1 $2").replace(/^./, (c) => c.toUpperCase()).replace(/ ([A-Z])/g, (m) => m.toLowerCase());

  // ---------- App data ----------

  const APP_ERRORS = { timeout: "Timed out", "too-large": "Too large to export", failed: "Failed" };
  const appError = (e) => (e == null ? "" : APP_ERRORS[e] || "Failed");

  function appEntries(d) {
    const out = [];
    const add = (kind, list, group) => list.forEach((x, i) => out.push({ key: `${kind}${i}`, kind, group: group || (typeof x.section === "string" && x.section) || "General", x }));
    add("i", d.info);
    add("c", d.choices);
    const bySection = new Map();
    for (const e of out) bySection.set(e.group, (bySection.get(e.group) || 0) + 1);
    const order = [...bySection.keys()];
    out.sort((a, b) => order.indexOf(a.group) - order.indexOf(b.group));
    add("d", d.data, "Data");
    return out;
  }

  function appValue(x) {
    if (x.masked) return MASK;
    return x.value == null ? "" : String(x.value);
  }

  function renderAppData(view) {
    const d = session.appData;
    if (d.broken) {
      page(view, `<h2>App data</h2><p class="note">This file couldn't be read, so its app data isn't shown. The rest of the session is unaffected.</p>`);
      return;
    }
    const entries = appEntries(d);
    const title = (e) => String(e.x.title ?? e.x.id ?? "Untitled");
    splitView(view, {
      emptyText: "Nothing here.",
      items: () => entries,
      keyOf: (e) => e.key,
      groupOf: (e) => e.group,
      rowHtml: (e, on) => {
        const err = appError(e.x.error);
        const sub = e.kind === "d" ? e.x.contentType || "" : err ? "" : appValue(e.x);
        const tag = e.kind !== "d" && e.x.masked && !err ? `<span class="pill">masked</span>` : err ? `<span class="pill warn">${esc(err)}</span>` : "";
        return `<a class="row plain" role="listitem" href="#appdata/${encodeURIComponent(e.key)}" data-key="${esc(e.key)}" aria-current="${on}"><span><div class="t">${esc(title(e))}</div><div class="s">${esc(sub)}</div></span>${tag}</a>`;
      },
      detail: (pane, e) => {
        const err = appError(e.x.error);
        const sub = e.kind === "i" ? "Info" : e.kind === "c" ? "Choice" : "Data";
        pane.insertAdjacentHTML("beforeend", `<div class="dhead"><div class="who"><h2>${esc(title(e))}</h2><div class="s">${esc(e.kind === "d" ? sub : `${e.group} · ${sub}`)}</div></div></div>`);
        if (err) {
          pane.insertAdjacentHTML("beforeend", `<div class="callout bad"><div><b>${esc(err)}</b></div></div>`);
          return;
        }
        if (e.kind === "d") {
          const body = typeof e.x.body === "string" ? e.x.body : "";
          if (!body) pane.insertAdjacentHTML("beforeend", `<div class="sec"><h3>Body</h3><p class="quiet">No body.</p></div>`);
          else pane.append(bodySection("Body", { text: body, mime: e.x.contentType || "", bytes: new TextEncoder().encode(body).length, state: "captured" }, `appdata-${e.key}`, pane));
          return;
        }
        const masked = e.x.masked ? ` <span class="pill">masked</span>` : "";
        pane.insertAdjacentHTML("beforeend", `<div class="sec"><h3>Value${masked}</h3>${e.x.value == null && !e.x.masked ? `<p class="quiet">No value.</p>` : `<dl class="kv"><dt>${esc(title(e))}</dt><dd>${esc(appValue(e.x))}</dd></dl>`}</div>`);
      },
    });
  }

  function renderScreenshot(view) {
    view.className = "view page";
    view.innerHTML = `<figure class="shot"><img alt="The app's screen when the session was shared"><figcaption class="note">The screen as it was shown when QA shared the session. Screenshots aren't masked.</figcaption></figure>`;
    view.querySelector("img").src = session.screenshot;
    view._select = () => document.body.classList.remove("detail-open");
  }

  const RENDER = { network: renderNetwork, events: renderEvents, crashes: renderCrashes, webview: renderWebView, flags: renderFlags, launch: renderLaunch, appdata: renderAppData, screenshot: renderScreenshot };

  // ---------- Opening files ----------

  function showError(error) {
    const title = error instanceof FileError ? error.title : "This file couldn't be opened.";
    const detail = error instanceof FileError ? error.text : "It isn't a Bugeye session the viewer understands.";
    if (session) return banner(`${title} ${detail}`);
    $("error-title").textContent = title;
    $("error-text").textContent = detail;
    $("error").hidden = false;
  }
  function hideError() {
    $("error").hidden = true;
  }
  function banner(message) {
    $("banner-text").textContent = message;
    $("banner").hidden = false;
  }

  let opening = 0;
  async function open(buffer, name) {
    const ticket = ++opening;
    $("banner").hidden = true;
    try {
      const s = await openBytes(buffer, name);
      if (ticket !== opening) return;
      ui.tab = null;
      // A deep link (#network/<id>) applies to the first file; a new file starts at the top.
      if (session && location.hash) history.replaceState(null, "", location.pathname + location.search);
      show(s);
    } catch (error) {
      if (ticket !== opening) return;
      if (!(error instanceof FileError)) console.error(error);
      showError(error);
    }
  }
  async function openFile(file) {
    if (!file) return;
    if (file.size > 512 * 1048576) return showError(new FileError("This file is too large.", "Bugeye sessions are far smaller than 512 MB, so this probably isn't one."));
    open(await file.arrayBuffer(), file.name);
  }
  async function openSample() {
    try {
      const res = await fetch("sample.bugeye");
      if (!res.ok) throw new Error(String(res.status));
      open(await res.arrayBuffer(), "Fernway sample.bugeye");
    } catch {
      showError(new FileError("The sample couldn't be loaded.", "Open this page from bugeye-dev.github.io, or choose a file of your own."));
    }
  }

  function start() {
    const old = document.querySelector(".old");
    if (old) old.remove();
    $("file").addEventListener("change", (e) => {
      openFile(e.target.files[0]);
      e.target.value = "";
    });
    $("choose").addEventListener("click", () => $("file").click());
    $("sample").addEventListener("click", openSample);
    $("open-another").addEventListener("click", () => $("file").click());
    $("banner-close").addEventListener("click", () => ($("banner").hidden = true));

    let depth = 0;
    const dropping = $("dropping");
    const hasFiles = (e) => e.dataTransfer && [...e.dataTransfer.types].includes("Files");
    addEventListener("dragenter", (e) => {
      if (!hasFiles(e)) return;
      e.preventDefault();
      depth++;
      if (session) dropping.hidden = false;
      else $("drop").classList.add("over");
    });
    addEventListener("dragover", (e) => {
      if (hasFiles(e)) e.preventDefault();
    });
    addEventListener("dragleave", () => {
      if (--depth > 0) return;
      depth = 0;
      dropping.hidden = true;
      $("drop").classList.remove("over");
    });
    addEventListener("drop", (e) => {
      if (!hasFiles(e)) return;
      e.preventDefault();
      depth = 0;
      dropping.hidden = true;
      $("drop").classList.remove("over");
      openFile(e.dataTransfer.files[0]);
    });

    $("tabs").addEventListener("click", (e) => {
      const b = e.target.closest("button[data-tab]");
      if (b) go(b.dataset.tab, ui.selected[b.dataset.tab] || "");
    });
    $("tabs").addEventListener("keydown", (e) => {
      const step = { ArrowRight: 1, ArrowLeft: -1 }[e.key];
      if (!step) return;
      const buttons = [...$("tabs").querySelectorAll("button")];
      const at = buttons.findIndex((b) => b.dataset.tab === ui.tab);
      const next = buttons[(at + step + buttons.length) % buttons.length];
      go(next.dataset.tab, ui.selected[next.dataset.tab] || "", true);
      next.focus();
    });
    addEventListener("hashchange", route);
    addEventListener("keydown", (e) => {
      if (!session || e.metaKey || e.ctrlKey || e.altKey) return;
      const typing = /^(INPUT|TEXTAREA)$/.test(document.activeElement && document.activeElement.tagName);
      if (e.key === "/" && !typing) {
        const search = document.querySelector(`#view-${ui.tab} .search`);
        if (search) {
          e.preventDefault();
          search.focus();
        }
      } else if (e.key === "Escape" && !typing && location.hash.includes("/")) {
        go(ui.tab, "");
      }
    });

    if (new URLSearchParams(location.search).has("sample")) openSample();
  }

  start();
})();
