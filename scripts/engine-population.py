#!/usr/bin/env python3
"""Rank Commander decks by how much resource-engine play they contain.

For each deck (Forge's official precons, plus any decklists given), count:
  - engine cards by category, from the cards' Oracle text in Forge's card scripts;
  - the Commander Spellbook combos the deck can assemble (local snapshot; generic requirements left out,
    must-be-commander checked), by kind.

Used to choose the engine-heavy benchmark population (research/AI_COMPETENCY.md). Offline: no network.

  scripts/engine-population.py [--top 30] [decks/*.txt ...]
"""
import argparse, gzip, json, os, re, sys
from collections import Counter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "vendor/forge/forge-gui/res")

CATEGORIES = {
    "tokens": r"\bcreate[s]? [^.]*\btokens?\b",
    "aristocrat": r"whenever (a|another|one or more)[^.]*creatures?[^.]* (dies|die|is put into a graveyard)",
    "sac outlet": r"(^|\n)[^:\n]*\bsacrifice (a|an|another|two|x)\b[^:\n]*:",
    "sac mana": r"(^|\n)[^:\n]*\bsacrifice (a|an|another)\b[^:\n]*:[^\n]*\badd \{",
    "untap": r"\buntap (target|another|all|each|up to)\b",
    "counters": r"(proliferate|remove (a|an|one|x) \+1/\+1 counters? from|double the number of [^.]*counters|twice that many [^.]*counters)",
    "doubler": r"(twice that many|create that many [^.]*plus|that many plus one)",
    "recursion": r"return [^.]*from (your|a|target player's) graveyard to (the battlefield|your hand)",
    "drain": r"(each opponent loses \d+ life|each opponent loses|target (player|opponent) loses \d+ life|deals \d+ damage to (each opponent|any target|target player))",
    "disruption": r"(counter target (spell|activated|ability)|destroy target (artifact|enchantment|nonland permanent|permanent)|exile target (artifact|enchantment|nonland permanent|permanent|card from a graveyard)|exile (each opponent's|all cards from) graveyard)",
}


def oracle_index():
    out = {}
    folder = os.path.join(RES, "cardsfolder")
    for sub in os.listdir(folder):
        d = os.path.join(folder, sub)
        if not os.path.isdir(d):
            continue
        for f in os.listdir(d):
            try:
                text = open(os.path.join(d, f), encoding="utf-8").read()
            except OSError:
                continue
            name = re.search(r"^Name:(.*)$", text, re.M)
            orc = re.findall(r"^Oracle:(.*)$", text, re.M)
            if name:
                out[norm(name.group(1))] = "\n".join(o.replace("\\n", "\n") for o in orc).lower()
    return out


def norm(name):
    name = name.split(" // ")[0]
    return re.sub(r"[^a-z0-9]", "", name.lower().replace("æ", "ae"))


def read_deck(path):
    """(title, {card: count}, {commander names})."""
    title, cards, commanders, section = os.path.basename(path), Counter(), set(), "main"
    for line in open(path, encoding="utf-8"):
        line = line.strip()
        if line.startswith("Name="):
            title = line[5:]
        if line.startswith("["):
            section = line.strip("[]").lower()
            continue
        if line.lower() in ("commander", "commander:"):
            section = "commander"
            continue
        m = re.match(r"^(\d+)x?\s+([^|(\[]+)", line)
        if m and section not in ("metadata", "sideboard"):
            n = norm(m.group(2).strip())
            cards[n] += int(m.group(1))
            if section == "commander":
                commanders.add(n)
    return title, cards, commanders


def snapshot():
    d = os.path.join(ROOT, "data/spellbook")
    meta = json.load(open(os.path.join(d, "SNAPSHOT.json")))
    path = os.path.join(d, meta["file"])
    if not os.path.exists(path):
        sys.exit("no Commander Spellbook snapshot: run scripts/spellbook-snapshot.py first")
    rows = []
    with gzip.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            p = line.rstrip("\n").split("\t")
            if len(p) < 7 or p[5]:
                continue
            uses = []
            for u in p[4].split("|"):
                at = u.rfind("@")
                uses.append((norm(u[:at] if at >= 0 else u), u.endswith("*")))
            rows.append((p[1], uses))
    return meta, rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--top", type=int, default=30)
    ap.add_argument("--json", help="write every deck's counts here")
    ap.add_argument("lists", nargs="*")
    a = ap.parse_args()
    oracle = oracle_index()
    meta, variants = snapshot()
    pre = os.path.join(RES, "quest/commanderprecons")
    paths = sorted(os.path.join(pre, f) for f in os.listdir(pre) if f.endswith(".dck")) + a.lists
    rows = []
    for path in paths:
        title, cards, cmd = read_deck(path)
        cat = Counter()
        for c in cards:
            text = oracle.get(c, "")
            for k, rx in CATEGORIES.items():
                if re.search(rx, text):
                    cat[k] += 1
        kinds, pieces = Counter(), set()
        for kind, uses in variants:
            if all(n in cards and (not star or n in cmd) for n, star in uses):
                kinds[kind] += 1
                pieces.update(n for n, _ in uses)
        engine = sum(cat[k] for k in ("tokens", "aristocrat", "sac outlet", "untap", "counters", "doubler", "recursion"))
        rows.append(dict(deck=title, combos=dict(kinds), comboPieces=len(pieces), categories=dict(cat), engineCards=engine))
    rows.sort(key=lambda r: (-sum(r["combos"].values()), -r["engineCards"]))
    keys = list(CATEGORIES)
    print(f"Commander Spellbook {meta['version']}; {len(rows)} decks; categories from Oracle text")
    print(f"{'deck':42} {'win':>4} {'mana':>4} {'res':>4} {'lock':>4} " + " ".join(f"{k[:6]:>6}" for k in keys))
    for r in rows[: a.top]:
        c = r["combos"]
        print(f"{r['deck'][:42]:42} {c.get('win', 0):4} {c.get('mana', 0):4} {c.get('resource', 0):4} {c.get('lock', 0):4} "
              + " ".join(f"{r['categories'].get(k, 0):6}" for k in keys))
    if a.json:
        json.dump(dict(spellbook=meta["version"], decks=rows), open(a.json, "w"), indent=1)


if __name__ == "__main__":
    main()
