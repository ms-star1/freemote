#!/usr/bin/env python3
"""Erzeugt app/src/main/assets/codes.txt aus Flipper-IRDB-Dateien (CC0).

Aufruf: python3 tools/gen_codes.py <ordner-mit-.ir-dateien>
Dateinamen: <Marke>__<Modell>.ir (so wie von tools/fetch_irdb.sh geladen).

Gruppierung: Fernbedienungen mit gleichem Ein/Aus-Signal bilden einen Code-Satz.
Pro Taste gewinnt das Signal, das in den meisten Dateien dieses Satzes vorkommt.
"""
import sys, re, pathlib, collections
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from irparse import parse, le

BRANDS = [("samsung", "Samsung"), ("lg", "LG"), ("sony", "Sony"), ("philips", "Philips"),
          ("panasonic", "Panasonic"), ("tcl", "TCL"), ("hisense", "Hisense"), ("grundig", "Grundig")]
MAX_SETS = 8
MIN_KEYS = 6

ALIASES = {
    "POWER": ["power", "on_off", "pwr", "power_toggle", "standby", "power_on_off"],
    "VOL_UP": ["vol_up", "volume_up", "vol+", "volup", "vol_+"],
    "VOL_DOWN": ["vol_dn", "vol_down", "volume_down", "vol-", "voldown", "vol_-"],
    "MUTE": ["mute"],
    "CH_UP": ["ch_next", "ch_up", "channel_up", "ch+", "p+", "chup"],
    "CH_DOWN": ["ch_prev", "ch_down", "channel_down", "ch-", "p-", "chdown"],
    "UP": ["up", "up_arrow", "arrow_up", "cursor_up"],
    "DOWN": ["down", "down_arrow", "arrow_down", "cursor_down"],
    "LEFT": ["left", "left_arrow", "arrow_left", "cursor_left"],
    "RIGHT": ["right", "right_arrow", "arrow_right", "cursor_right"],
    "OK": ["ok", "enter", "select"],
    "BACK": ["back", "return"],
    "EXIT": ["exit"],
    "HOME": ["home", "smart_hub", "smarthub", "smart"],
    "MENU": ["menu", "settings", "setup"],
    "TOOLS": ["tools", "options", "option", "q_menu", "qmenu"],
    "INFO": ["info", "display", "i"],
    "GUIDE": ["guide", "epg", "tv_guide"],
    "SOURCE": ["source", "input", "av", "tv/av", "hdmi"],
    "LIST": ["ch_list", "list", "chlist"],
    "PRE_CH": ["pre_ch", "pre-ch", "last", "prech", "previous_channel"],
    "TEXT": ["text", "txt", "teletext", "ttx_mix", "ttx"],
    "SUBTITLE": ["subtitle", "sttl", "subt", "ad_subt", "cc"],
    "PLAY": ["play"],
    "PAUSE": ["pause"],
    "PLAY_PAUSE": ["play_pause", "play/pause", "play_pa"],
    "STOP": ["stop"],
    "REW": ["rewind", "rew", "rwd", "fast_ba", "reverse", "fast_back", "rw"],
    "FF": ["fast_forward", "forward", "ff", "fwd", "fast_fwd", "fastforward", "fast_fo", "fw"],
    "RED": ["red", "a"],
    "GREEN": ["green", "b"],
    "YELLOW": ["yellow", "c"],
    "BLUE": ["blue", "d"],
    "NETFLIX": ["netflix"],
    "YOUTUBE": ["youtube"],
    "PRIME": ["prime", "prime_video", "primevideo", "amazon"],
}
for d in range(10):
    ALIASES[f"D{d}"] = [str(d), f"num_{d}", f"key_{d}", f"btn_{d}"]
LOOKUP = {}
for key, al in ALIASES.items():
    for a in al:
        LOOKUP.setdefault(a, key)

PROTOS = {"Samsung32", "NEC", "NECext", "Kaseikyo", "SIRC", "SIRC15", "SIRC20", "RC5", "RC5X", "RC6", "RCA"}

def sig_of(s):
    if s.get("type") == "parsed":
        if s.get("protocol") not in PROTOS:
            return None
        return ("P", s["protocol"], le(s["address"]), le(s["command"]))
    if s.get("type") == "raw":
        data = [int(round(float(x))) for x in s.get("data", "").split()]
        if len(data) < 4 or sum(data) > 1_500_000:
            return None
        if len(data) % 2 == 0:  # muss mit einem Puls (mark) enden
            data = data[:-1]
        freq = int(float(s.get("frequency", "38000")))
        return ("R", freq, tuple(max(1, min(v, 200000)) for v in data))
    return None

def remote_keys(path):
    keys = {}
    for s in parse(path):
        key = LOOKUP.get(s["name"].strip().lower().replace(" ", "_"))
        if key and key not in keys:
            sig = sig_of(s)
            if sig:
                keys[key] = sig
    return keys

def model_name(fname, brand):
    m = fname.split("__", 1)[1].rsplit(".", 1)[0]
    m = re.sub(rf"^{brand}[_ -]?", "", m, flags=re.I)
    m = re.sub(r"^(TV[_ ]?)", "", m, flags=re.I).replace("_", " ").strip()
    if not m or m.isdigit() or m.upper() in ("UNKNOWN", "GENERIC", "UNIVERSAL", "FULL"):
        return ""
    return m

def fmt(sig):
    if sig[0] == "P":
        return f"{sig[1]} {sig[2]} {sig[3]}"
    return f"RAW {sig[1]} " + " ".join(map(str, sig[2]))

def main(folder):
    folder = pathlib.Path(folder)
    out = ["# Freemote IR-Codes. Erzeugt von tools/gen_codes.py aus Flipper-IRDB (CC0).",
           "# B <id> <Name> | S <id> <Anzahl Fernbedienungen> <Beispielmodelle> | K <Taste> <Protokoll> <Adresse> <Befehl> | K <Taste> RAW <Hz> <us...>"]
    for bid, bname in BRANDS:
        files = sorted(f for f in folder.iterdir() if f.name.lower().startswith(bid + "__"))
        clusters = collections.OrderedDict()
        for f in files:
            keys = remote_keys(f)
            if "POWER" not in keys or len(keys) < 3:
                continue
            clusters.setdefault(keys["POWER"], []).append((f.name, keys))
        sets = []
        for power, members in clusters.items():
            votes = collections.defaultdict(collections.Counter)
            for _, keys in members:
                for k, s in keys.items():
                    votes[k][s] += 1
            merged = {k: c.most_common(1)[0][0] for k, c in votes.items()}
            if len(merged) < MIN_KEYS:
                continue
            models = [model_name(n, bname) for n, _ in members]
            sets.append((len(members), len(merged), models, merged))
        # Viele Fernbedienungen zuerst, dann viele Tasten; Duplikate (gleiche Tastenbelegung) weg
        sets.sort(key=lambda x: (-x[0], -x[1]))
        seen, kept = set(), []
        for s in sets:
            sig = tuple(sorted((k, v) for k, v in s[3].items() if k in ("POWER", "VOL_UP", "MUTE")))
            if sig in seen:
                continue
            seen.add(sig)
            kept.append(s)
        kept = kept[:MAX_SETS]
        out.append(f"B {bid} {bname}")
        for i, (count, nkeys, models, merged) in enumerate(kept, 1):
            ex = ",".join([m for m in sorted(set(models), key=models.index) if m][:3]).replace(" ", "_") or "-"
            out.append(f"S {bid}-{i} {count} {ex}")
            order = list(ALIASES.keys())
            for k in sorted(merged, key=order.index):
                out.append(f"K {k} {fmt(merged[k])}")
        print(f"{bname:10} {len(files):3} Dateien -> {len(kept)} Sätze: " +
              ", ".join(f"{c}x/{n}T" for c, n, _, _ in kept), file=sys.stderr)
    dest = pathlib.Path(__file__).parent.parent / "app/src/main/assets/codes.txt"
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_text("\n".join(out) + "\n")
    print(f"{dest}: {dest.stat().st_size // 1024} KB", file=sys.stderr)

if __name__ == "__main__":
    main(sys.argv[1])
