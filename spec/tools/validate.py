#!/usr/bin/env python3
"""Checks spec fixtures against their schemas; `--documents <dir>` checks files a platform wrote."""
import json
import re
import sys
from pathlib import Path

from jsonschema import Draft202012Validator
from referencing import Registry, Resource

SPEC = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(Path(__file__).resolve().parent))
import accent  # noqa: E402
SCHEMAS = {}
resources = []
for p in sorted((SPEC / "schemas").glob("*.schema.json")):
    doc = json.loads(p.read_text(encoding="utf-8"))
    Draft202012Validator.check_schema(doc)
    SCHEMAS[p.name[: -len(".schema.json")]] = doc
    resources.append((doc["$id"], Resource.from_contents(doc)))
REGISTRY = Registry().with_resources(resources)


def validator(name):
    return Draft202012Validator(SCHEMAS[name], registry=REGISTRY)


def prefix_of(path):
    # Longest schema name before the first dot wins: `mock-rules.x.json` is mock-rules.
    stem = path.name
    best = None
    for name in list(SCHEMAS) + ["crash-log"]:
        if stem.startswith(name + ".") and (best is None or len(name) > len(best)):
            best = name
    if best is None:
        raise SystemExit(f"no schema for fixture {path.name}")
    return best


def errors(path, prefix=None):
    prefix = prefix or prefix_of(path)
    text = path.read_text(encoding="utf-8")
    out = []
    if path.suffix == ".jsonl":
        lines = [l for l in text.split("\n") if l.strip()]
        for i, line in enumerate(lines):
            schema = "crash-log-header" if i == 0 else "crash-log-record"
            try:
                doc = json.loads(line)
            except json.JSONDecodeError as e:
                out.append(f"line {i + 1}: not JSON ({e})")
                continue
            out += [f"line {i + 1}: {e.message}" for e in validator(schema).iter_errors(doc)]
        if not lines:
            out.append("empty file (header line required)")
        return out
    try:
        doc = json.loads(text)
    except json.JSONDecodeError as e:
        return [f"not JSON ({e})"]
    return [e.message for e in validator(prefix).iter_errors(doc)]


FORMAT_SCHEMAS = {
    "bugeye/session": "session-manifest",
    "bugeye/events": "events",
    "bugeye/crash-log": "crash-log",
    "bugeye/mock-rules": "mock-rules",
    "bugeye/web-trail": "web-trail",
    "bugeye/launch-stats": "launch-stats",
    "bugeye/flags": "flags",
    "bugeye/app-data": "app-data",
}

ISO_MS_UTC = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$")
UUID_RE = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
BODY_STATES = ["absent", "pending", "captured", "truncated", "incomplete", "binary", "tooLarge", "notReadable"]
NEEDS_TEXT = {"captured", "truncated", "incomplete"}
HAR_PHASES = ["blocked", "dns", "connect", "ssl", "send", "wait", "receive"]


def require(obj, keys, where, out, types=None):
    if not isinstance(obj, dict):
        out.append(f"{where}: not an object")
        return {}
    for key in keys:
        if key not in obj:
            out.append(f"{where}: missing '{key}'")
        elif types and key in types and not isinstance(obj[key], types[key]):
            out.append(f"{where}.{key}: wrong type ({type(obj[key]).__name__})")
    return obj


def is_int(value):
    return isinstance(value, int) and not isinstance(value, bool)


def har_errors(doc):
    out = []
    log = require(doc, ["log"], "root", out).get("log")
    log = require(log, ["version", "creator", "entries"], "log", out, {"entries": list})
    if log.get("version") != "1.2":
        out.append(f"log.version: expected '1.2', got {log.get('version')!r}")
    require(log.get("creator"), ["name", "version"], "log.creator", out)
    previous = None
    for i, entry in enumerate(log.get("entries") or []):
        w = f"entries[{i}]"
        entry = require(entry, ["startedDateTime", "time", "request", "response", "cache", "timings", "_bugeye"], w, out)
        started = entry.get("startedDateTime")
        if not (isinstance(started, str) and ISO_MS_UTC.match(started)):
            out.append(f"{w}.startedDateTime: expected ISO 8601 UTC with milliseconds, got {started!r}")
        elif previous is not None and started < previous:
            out.append(f"{w}.startedDateTime: entries are not ordered by start time")
        previous = started if isinstance(started, str) else previous
        if not is_int(entry.get("time")) or entry.get("time", 0) < 0:
            out.append(f"{w}.time: expected a non-negative integer")

        req = require(entry.get("request"), ["method", "url", "httpVersion", "cookies", "headers", "queryString",
                                              "headersSize", "bodySize"], f"{w}.request", out)
        for key in ("cookies", "headers", "queryString"):
            if not isinstance(req.get(key), list):
                out.append(f"{w}.request.{key}: not a list")
        for h in req.get("headers") or []:
            require(h, ["name", "value"], f"{w}.request.headers[]", out)
        for q in req.get("queryString") or []:
            require(q, ["name", "value"], f"{w}.request.queryString[]", out)
        if "postData" in req:
            require(req["postData"], ["mimeType", "text"], f"{w}.request.postData", out)

        res = require(entry.get("response"), ["status", "statusText", "httpVersion", "cookies", "headers", "content",
                                               "redirectURL", "headersSize", "bodySize"], f"{w}.response", out)
        if not is_int(res.get("status")):
            out.append(f"{w}.response.status: not an integer")
        for c in (res.get("cookies") or []) + (req.get("cookies") or []):
            require(c, ["name", "value"], f"{w} cookie", out)
        content = require(res.get("content"), ["size", "mimeType"], f"{w}.response.content", out)
        if not is_int(content.get("size")) or content.get("size", 0) < 0:
            out.append(f"{w}.response.content.size: expected a non-negative integer")
        if "encoding" in content and content["encoding"] != "base64":
            out.append(f"{w}.response.content.encoding: only 'base64' is written")

        timings = require(entry.get("timings"), ["send", "wait", "receive"], f"{w}.timings", out)
        for key in HAR_PHASES:
            if key in timings and not is_int(timings[key]):
                out.append(f"{w}.timings.{key}: not an integer")
        total = sum(timings[k] for k in HAR_PHASES if is_int(timings.get(k)) and timings[k] >= 0)
        if is_int(entry.get("time")) and total != entry["time"]:
            out.append(f"{w}: time {entry['time']} != sum of non-negative timings {total}")

        out += bugeye_errors(entry.get("_bugeye"), res, req, w)
    return out


def bugeye_errors(custom, res, req, w):
    out = []
    custom = require(custom, ["id", "state", "requestBodyState", "responseBodyState"], f"{w}._bugeye", out)
    if not (isinstance(custom.get("id"), str) and UUID_RE.match(custom["id"])):
        out.append(f"{w}._bugeye.id: expected a lowercase UUID, got {custom.get('id')!r}")
    if custom.get("state") not in ("inFlight", "completed", "failed"):
        out.append(f"{w}._bugeye.state: unknown {custom.get('state')!r}")
    if custom.get("state") != "completed" and res.get("status") != 0:
        out.append(f"{w}: state {custom.get('state')!r} but response.status is {res.get('status')!r} (expected 0)")
    if custom.get("state") == "failed" and "_error" not in res:
        out.append(f"{w}: failed entry has no response._error")
    mock = custom.get("mock")
    if mock is not None:
        require(mock, ["ruleName", "action", "delayMs"], f"{w}._bugeye.mock", out)
        if mock.get("action") not in ("respond", "fail", "passthrough"):
            out.append(f"{w}._bugeye.mock.action: unknown {mock.get('action')!r}")
        if "ruleId" in mock and not (isinstance(mock["ruleId"], str) and UUID_RE.match(mock["ruleId"])):
            out.append(f"{w}._bugeye.mock.ruleId: not a lowercase UUID")
    if "redirectHop" in custom and not isinstance(custom["redirectHop"], bool):
        out.append(f"{w}._bugeye.redirectHop: not a boolean")
    body_schema = validator("body-capture")
    for key, where, text in (("requestBodyState", req.get("postData") or {}, "text"),
                             ("responseBodyState", res.get("content") or {}, "text")):
        state = custom.get(key)
        if not isinstance(state, dict):
            continue
        if "text" in state or "encoding" in state:
            out.append(f"{w}._bugeye.{key}: must not repeat text or encoding (they live in postData/content)")
        name = state.get("state")
        if name not in BODY_STATES:
            out.append(f"{w}._bugeye.{key}.state: unknown {name!r}")
            continue
        # The stored object has no text, so give the states that need one a placeholder.
        probe = dict(state, **({"text": ""} if name in NEEDS_TEXT else {}))
        out += [f"{w}._bugeye.{key}: {e.message}" for e in body_schema.iter_errors(probe)]
        if name in ("absent", "tooLarge", "notReadable") and text in where:
            out.append(f"{w}: {key} is {name!r} but the HAR carries text")
        if name in NEEDS_TEXT and text not in where:
            out.append(f"{w}: {key} is {name!r} but the HAR has no text")
    return out


def document_errors(path):
    text = path.read_text(encoding="utf-8")
    if path.suffix == ".har":
        try:
            return har_errors(json.loads(text))
        except json.JSONDecodeError as e:
            return [f"not JSON ({e})"]
    first = text.split("\n", 1)[0] if path.suffix == ".jsonl" else text
    try:
        fmt = json.loads(first).get("format")
    except (json.JSONDecodeError, AttributeError):
        return ["no readable 'format' field"]
    schema = FORMAT_SCHEMAS.get(fmt)
    if schema is None:
        return [f"unknown format {fmt!r}"]
    return errors(path, schema)


def check_documents(directory):
    bad = checked = 0
    for path in sorted(Path(directory).iterdir()):
        if path.suffix not in (".json", ".jsonl", ".har"):
            continue
        checked += 1
        errs = document_errors(path)
        if errs:
            bad += 1
            print(f"FAIL {path.name}")
            for e in errs[:10]:
                print(f"     {e}")
        else:
            print(f"ok   {path.name}")
    if checked == 0:
        print(f"FAIL no .json, .jsonl or .har files in {directory}")
        return 1
    print(f"{checked} document(s) checked; {bad} problem(s)")
    return 1 if bad else 0


def check_accent_vectors():
    path = SPEC / "fixtures" / "accent" / "vectors.json"
    cases = json.loads(path.read_text(encoding="utf-8"))
    bad = 0
    for case in cases:
        got = accent.resolve(case["source"], case["input"])
        want = (case["expected"]["accent"], case["expected"]["onAccent"], case["expected"]["usedFallback"])
        text = accent.resolve_text(case["source"], case["input"])
        if text != (case["expected"]["accentTextLight"], case["expected"]["accentTextDark"]):
            bad += 1
            print(f"FAIL accent vector '{case['name']}': accentText reference gives {text}")
        if got != want:
            bad += 1
            print(f"FAIL accent vector '{case['name']}': reference gives {got}, file says {want}")
    return len(cases), bad


def main():
    if len(sys.argv) == 3 and sys.argv[1] == "--documents":
        return check_documents(sys.argv[2])
    if len(sys.argv) > 1:
        print("usage: validate.py [--documents <dir>]")
        return 2
    bad = 0
    n_valid = n_invalid = 0
    for path in sorted((SPEC / "fixtures" / "valid").iterdir()):
        n_valid += 1
        errs = errors(path)
        if errs:
            bad += 1
            print(f"FAIL (valid fixture rejected) {path.name}: {errs[0]}")
    for path in sorted((SPEC / "fixtures" / "invalid").iterdir()):
        n_invalid += 1
        if not errors(path):
            bad += 1
            print(f"FAIL (invalid fixture accepted) {path.name}")
    covered = {prefix_of(p) for p in (SPEC / "fixtures" / "valid").iterdir()}
    covered_i = {prefix_of(p) for p in (SPEC / "fixtures" / "invalid").iterdir()}
    for name in (set(SCHEMAS) - {"common", "crash-log-header", "crash-log-record"}) | {"crash-log"}:
        if name not in covered or name not in covered_i:
            bad += 1
            print(f"FAIL schema '{name}' lacks a valid or an invalid fixture")
    n_red = 0
    for path in sorted((SPEC / "fixtures" / "redaction").glob("*.json")):
        n_red += 1
        try:
            json.loads(path.read_text(encoding="utf-8"))
        except json.JSONDecodeError as e:
            bad += 1
            print(f"FAIL redaction vector not JSON {path.name}: {e}")
    n_accent, accent_bad = check_accent_vectors()
    bad += accent_bad
    print(
        f"{n_valid} valid, {n_invalid} invalid, {n_red} redaction files, "
        f"{n_accent} accent vectors checked; {bad} problem(s)"
    )
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
