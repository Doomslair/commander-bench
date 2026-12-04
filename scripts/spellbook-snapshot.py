#!/usr/bin/env python3
"""Converts Commander Spellbook's bulk export (variants.json) into the pinned snapshot the bench reads offline.

Usage: python3 -I scripts/spellbook-snapshot.py <variants.json> <out-dir>

Keeps the variants that are status OK and legal in Commander, one line each, tab separated:
    id  kind  bracket  popularity  cards  requires  features
kind      win | lock | mana | resource (from the produced features, see KIND below)
cards     the cards it uses, '|' separated; each is Name@Zones, zones as Spellbook writes them (B battlefield,
          H hand, G graveyard, L library, E exile, C command zone), '*' after the zones when it must be the commander
requires  the generic requirements (templates such as "a sacrifice outlet"), '|' separated, empty if none
features  what it produces, ';' separated
Writes variants-<version>.tsv.gz and SNAPSHOT.json (source, version, export timestamp, sha256 of the export, counts).
The bench never downloads anything: refreshing the snapshot is this script, run by hand, and a commit.
"""
import gzip, hashlib, json, os, sys

NOT_WIN = ("unable to lose", "can't lose", "chooses to lose", "self-mill", "to creatures", "to all creatures",
           "to most creatures", "to some creatures", "all players")


def is_win(f):
    low = f.lower()
    if any(x in low for x in NOT_WIN):
        return False
    return (low.startswith("win the game") or "lose the game" in low or "loses the game" in low
            or "lethal damage to opponents" in low
            or any(low.startswith(p + w) for p in ("infinite ", "near-infinite ")
                   for w in ("damage", "combat damage", "lifeloss", "mill")))


def is_lock(f):
    low = f.lower()
    return (low == "lock" or low.startswith("locks out") or low.startswith("infinite turns")
            or low.startswith("opponents skip their untap") or "skips all their future turns" in low)


def kind(features):
    if any(is_win(f) for f in features):
        return "win"
    if any(is_lock(f) for f in features):
        return "lock"
    if any(f.startswith("Infinite") and "mana" in f for f in features):
        return "mana"
    return "resource"


def clean(s):
    return s.replace("\t", " ").replace("\n", " ").replace("|", "/")


def main(src, out):
    h = hashlib.sha256()
    with open(src, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    d = json.load(open(src))
    kept, kinds = [], {}
    for v in d["variants"]:
        if v["status"] != "OK" or not v.get("legalities", {}).get("commander"):
            continue
        cards = []
        for u in v["uses"]:
            name = clean(u["card"]["name"])
            tag = name + "@" + "".join(u.get("zoneLocations") or []) + ("*" if u.get("mustBeCommander") else "")
            cards += [tag] * max(1, u.get("quantity") or 1)
        reqs = [clean(r["template"]["name"]) for r in v["requires"] for _ in range(max(1, r.get("quantity") or 1))]
        feats = sorted({p["feature"]["name"] for p in v["produces"]})
        k = kind(set(feats))
        kinds[k] = kinds.get(k, 0) + 1
        kept.append("\t".join([v["id"], k, v.get("bracketTag") or "", str(v.get("popularity") or 0),
                               "|".join(cards), "|".join(reqs), ";".join(clean(f) for f in feats)]))
    kept.sort()
    name = "variants-%s.tsv.gz" % d["version"]
    # mtime 0: the same export gives the same bytes
    with gzip.GzipFile(os.path.join(out, name), "wb", mtime=0) as g:
        g.write(("\n".join(kept) + "\n").encode("utf-8"))
    meta = {"source": "https://json.commanderspellbook.com/variants.json", "version": d["version"],
            "exportTimestamp": d["timestamp"], "exportSha256": h.hexdigest(), "file": name,
            "variants": len(d["variants"]), "kept": len(kept), "kinds": kinds,
            "kept_rule": "status OK and legal in Commander"}
    json.dump(meta, open(os.path.join(out, "SNAPSHOT.json"), "w"), indent=1)
    print(json.dumps(meta, indent=1))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
