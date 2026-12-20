#!/usr/bin/env python3
"""Validate fetch-brand source package integrity, SVG syntax, refs, and shared channel tokens."""
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
EXPECTED_CHANNELS = {
    "stable":  ("#5B55E6", "#3E37BD", "#241F7D", ("0%", "0%", "100%", "100%"), "#15124A", True),
    "preview": ("#8C68FF", "#6044CF", "#3B2AA6", ("0%", "50%", "100%", "50%"), "#231457", True),
    "dev":     ("#9AD6FA", "#69B3F4", "#3C86EC", ("0%", "0%", "100%", "100%"), "#225E92", False),
}
EXPECTED_SVGS = [
    "fetch-adaptive-background-{ch}.svg",
    "fetch-adaptive-foreground-{ch}.svg",
    "fetch-favicon-{ch}.svg",
    "fetch-icon-{ch}-small.svg",
    "fetch-icon-{ch}.svg",
    "fetch-maskable-{ch}.svg",
]

errors = []
checked_svgs = 0

def check_svg(path: Path):
    global checked_svgs
    if not path.exists():
        errors.append(f"MISSING: {path.relative_to(ROOT)}")
        return None
    raw = path.read_text(encoding="utf-8")
    try:
        tree = ET.fromstring(raw)
    except ET.ParseError as e:
        errors.append(f"XML PARSE ERROR in {path.name}: {e}")
        return None
    checked_svgs += 1
    ids = set(re.findall(r'id="([^"]+)"', raw))
    refs = set(re.findall(r'url\(#([^)]+)\)', raw))
    missing_refs = refs - ids
    if missing_refs:
        errors.append(f"BROKEN url(#...) in {path.name}: {sorted(missing_refs)}")
    if tree.attrib.get("viewBox") != "0 0 1024 1024":
        errors.append(f"BAD viewBox in {path.name}: {tree.attrib.get('viewBox')}")
    return raw

# Check shared files
shared_json = ROOT / "shared" / "fetch-brand-tokens.json"
if not shared_json.exists():
    errors.append("MISSING: shared/fetch-brand-tokens.json")
else:
    json.loads(shared_json.read_text(encoding="utf-8"))

mono_raw = check_svg(ROOT / "shared" / "fetch-adaptive-monochrome.svg")
if mono_raw:
    for bad in ("<filter", "<mask", "<clipPath", "<linearGradient"):
        if bad in mono_raw:
            errors.append(f"Monochrome SVG must not contain {bad}")

# Check channels
for ch, (c0, c1, c2, vec, shadow, official) in EXPECTED_CHANNELS.items():
    cdir = ROOT / ch
    tpath = cdir / f"fetch-{ch}-tokens.json"
    if not tpath.exists():
        errors.append(f"MISSING: {tpath.relative_to(ROOT)}")
    else:
        data = json.loads(tpath.read_text(encoding="utf-8"))
        pal = data["palette"]
        if (pal["backgroundStart"]["hex"], pal["backgroundMid"]["hex"], pal["backgroundEnd"]["hex"]) != (c0, c1, c2):
            errors.append(f"TOKEN MISMATCH in {tpath.name}: background stops")
        if pal["tileShadow"]["hex"] != shadow:
            errors.append(f"TOKEN MISMATCH in {tpath.name}: shadow")
        if data["officialReleaseChannel"] != official:
            errors.append(f"TOKEN MISMATCH in {tpath.name}: officialReleaseChannel")
        ext_target = (tpath.parent / data["extends"]).resolve()
        if not ext_target.exists():
            errors.append(f"BROKEN extends in {tpath.name}: {data['extends']}")

    for tmpl in EXPECTED_SVGS:
        raw = check_svg(cdir / tmpl.format(ch=ch))
        if raw and "adaptive-foreground" not in tmpl:
            for hx in (c0, c1, c2):
                if hx not in raw:
                    errors.append(f"MISSING hex {hx} in {tmpl.format(ch=ch)}")
            x1, y1, x2, y2 = vec
            if f'x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}"' not in raw:
                errors.append(f"WRONG bg vector in {tmpl.format(ch=ch)}")
        if raw and "favicon" in tmpl and "<filter" in raw:
            errors.append(f"Favicon must not contain <filter>: {tmpl.format(ch=ch)}")

if errors:
    print("VALIDATION FAILED:")
    for e in errors:
        print("  -", e)
    sys.exit(1)

print(f"VALIDATION PASSED: {checked_svgs} SVGs, 4 JSON token files, all refs & shared channel tokens verified.")
