#!/usr/bin/env python3
"""Card usage audit over a tournament or speed run's game logs.

    python3 scripts/card-usage.py RUN_DIR [--config docs/results/tournament-ghave-v2/config.json] [--min-games 20]

For every card of every deck that played in the run: in how many games its deck played, how often it was cast,
activated or triggered (from the game logs), and whether its script carries an AI flag (AI:RemoveDeck:All or
:Random). Prints the nonland cards that were never cast or activated in at least --min-games games of their deck,
flagged cards first: the leads for cards the AI ignores. A card that was never drawn is also never cast, so a lead is
a lead, not a proof: check it with a fixture. Mana abilities are not in the saved logs (log type MANA is dropped), so
a card used only for mana counts as unused here.
"""
import argparse
import collections
import glob
import gzip
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "vendor/forge/forge-gui/res")


def deck_cards(entrant):
    """Card names of an entrant's deck (precon .dck or a decklist in decks/)."""
    if entrant.get("kind") == "precon":
        with open(os.path.join(RES, "quest/commanderprecons", entrant["precon"] + ".dck"), encoding="utf-8") as f:
            lines = f.read().splitlines()
    else:
        lines = entrant.get("list", "").splitlines()
    cards = []
    for line in lines:
        line = line.strip()
        m = re.match(r"^(\d+)\s+(.+?)(\|.*)?$", line)
        if m and not line.startswith("//"):
            cards.append(m.group(2).strip().rstrip("+"))
    return cards


_script_index = None


def script_text(name):
    global _script_index
    if _script_index is None:
        _script_index = {}
        for path in glob.glob(os.path.join(RES, "cardsfolder/**/*.txt"), recursive=True):
            with open(path, encoding="utf-8", errors="replace") as f:
                text = f.read()
            m = re.search(r"^Name:(.+)$", text, re.M)
            if m:
                _script_index[m.group(1).strip()] = text
    return _script_index.get(name, "")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("run")
    ap.add_argument("--config", default=os.path.join(ROOT, "docs/results/tournament-ghave-v2/config.json"))
    ap.add_argument("--min-games", type=int, default=20)
    a = ap.parse_args()
    cfg = json.load(open(a.config))
    decks = {}
    for e in cfg["entrants"]:
        try:
            decks[e["name"]] = deck_cards(e)
        except OSError as ex:
            print("skipped deck", e["name"], ex, file=sys.stderr)
    games = collections.Counter()
    used = collections.Counter()  # (deck, card) -> casts + activations
    trig = collections.Counter()
    for path in sorted(glob.glob(os.path.join(a.run, "logs", "*.txt.gz"))):
        seen = set()
        with gzip.open(path, "rt", encoding="utf-8", errors="replace") as f:
            for line in f:
                m = re.match(r"Mulligan: (.+?) has (kept|mulliganed)", line)
                if m:
                    seen.add(m.group(1))
                    continue
                m = re.match(r"Add To Stack: (.+?) (cast|activated|triggered) (.+?)( targeting .*)?$", line.rstrip())
                if m:
                    deck, verb, card = m.group(1), m.group(2), re.sub(r" \(\d+\)$", "", m.group(3))
                    (trig if verb == "triggered" else used)[(deck, card)] += 1
        for d in seen:
            games[d] += 1
    rows = []
    for deck, cards in decks.items():
        if games[deck] < a.min_games:
            continue
        for card in sorted(set(cards)):
            text = script_text(card)
            if re.search(r"^Types:[^\n]*\bLand\b", text, re.M) and "//" not in card:
                continue
            # a split or modal card is logged by the half that was cast
            n = sum(used[(deck, half.strip())] for half in card.split("//")) if "//" in card else used[(deck, card)]
            n += used[(deck, card)] if "//" in card else 0
            flag = "All" if "AI:RemoveDeck:All" in text else ("Random" if "AI:RemoveDeck:Random" in text else "")
            rows.append((deck, card, games[deck], n, trig[(deck, card)], flag))
    unused = [r for r in rows if r[3] == 0]
    total = len(rows)
    print(f"{len(games)} decks seen; nonland cards of decks with >= {a.min_games} games: {total}; never cast or activated: {len(unused)}")
    by_flag = collections.Counter(r[5] or "none" for r in unused)
    all_flag = collections.Counter(r[5] or "none" for r in rows)
    for k in ("All", "Random", "none"):
        if all_flag[k]:
            print(f"  flag {k:6}: {by_flag[k]} of {all_flag[k]} never used ({100.0 * by_flag[k] / all_flag[k]:.0f}%)")
    print()
    print("deck\tcard\tgames\tcast+activated\ttriggered\tAI flag")
    for r in sorted(unused, key=lambda r: (r[5] == "", -r[2], r[0], r[1])):
        print("\t".join(str(x) for x in r))


if __name__ == "__main__":
    main()
