"""Liest Flipper-IR-Dateien (.ir) ein. Gemeinsam genutzt von Analyse und Generator."""
import re, pathlib

def parse(path):
    sigs, cur = [], {}
    for line in pathlib.Path(path).read_text(errors="replace").splitlines():
        line = line.strip()
        if line.startswith("#") or not line:
            if cur.get("name"): sigs.append(cur)
            cur = {}
            continue
        if ":" in line:
            k, v = line.split(":", 1)
            cur[k.strip()] = v.strip()
    if cur.get("name"): sigs.append(cur)
    return sigs

def le(hexbytes):
    b = [int(x, 16) for x in hexbytes.split()]
    return sum(v << (8 * i) for i, v in enumerate(b))
