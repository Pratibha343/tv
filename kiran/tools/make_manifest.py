#!/usr/bin/env python3
"""Writes kiran/MANIFEST.txt: a checksum for every file in kiran/overlay, so a partial upload is caught by patch.py."""
import hashlib, os
HERE = os.path.dirname(os.path.abspath(__file__))
KIRAN = os.path.dirname(HERE)
overlay = os.path.join(KIRAN, "overlay")
lines = []
for root, _, files in os.walk(overlay):
    for f in files:
        full = os.path.join(root, f)
        rel = os.path.relpath(full, overlay).replace(os.sep, "/")
        lines.append(f"{hashlib.sha256(open(full, 'rb').read()).hexdigest()}  {rel}")
open(os.path.join(KIRAN, "MANIFEST.txt"), "w", encoding="utf-8").write("\n".join(sorted(lines, key=lambda l: l.split('  ', 1)[1])) + "\n")
print(f"MANIFEST.txt: {len(lines)} files")
