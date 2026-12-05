#!/usr/bin/env python3
"""Validate every spec fixture against its schema.

fixtures/valid/*   must pass; fixtures/invalid/*   must fail.
Schema is chosen by the filename prefix before the first '.', longest match
first (e.g. `mock-rules.respond-missing-status.json` -> mock-rules).
`*.jsonl` is crash-log: line 1 is checked against crash-log-header, every
other non-blank line against crash-log-record.
fixtures/redaction/*.json only need to be valid JSON.
"""
import json
import sys
from pathlib import Path

from jsonschema import Draft202012Validator
from referencing import Registry, Resource

SPEC = Path(__file__).resolve().parent.parent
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
    stem = path.name
    best = None
    for name in list(SCHEMAS) + ["crash-log"]:
        if stem.startswith(name + ".") and (best is None or len(name) > len(best)):
            best = name
    if best is None:
        raise SystemExit(f"no schema for fixture {path.name}")
    return best


def errors(path):
    """Return a list of error strings (empty = valid)."""
    prefix = prefix_of(path)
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


def main():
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
    print(f"{n_valid} valid, {n_invalid} invalid, {n_red} redaction files checked; {bad} problem(s)")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
