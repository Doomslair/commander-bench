#!/usr/bin/env python3
"""Static mechanic profile of Commander decks, from Forge's card scripts.

For each deck (Forge's Commander precons, and any decklist files given), counts the cards whose script uses each
mechanic of the competency matrix (research/competency-matrix.json), and lists the cards Forge has no script for.
Used to pick decks that exercise a mechanic often, instead of simulating every deck.

    scripts/deck-mechanics.py                      # every precon -> research/results/deck-mechanics.json
    scripts/deck-mechanics.py decks/custom/*.txt   # decklists too (lines "1 Card Name", sections ignored)
    scripts/deck-mechanics.py --top madness        # the precons that use a mechanic most
"""
import glob
import json
import os
import re
import sys
import unicodedata

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FORGE = os.path.join(ROOT, "vendor", "forge", "forge-gui", "res")

# mechanic -> regular expression over a card's script (case-sensitive where Forge's syntax is)
MECHANICS = {
    "madness": r"\bK:Madness\b",
    "discard_payoff": r"Mode\$ Discarded|Discard<|DB\$ Discard[^\n]*Defined\$ You",
    "dredge_selfmill": r"\bK:Dredge\b|DB\$ Mill[^\n]*Defined\$ You|\bSurveil\b",
    "graveyard_cast": r"\bK:(Flashback|Retrace|Escape|Jump-start|Unearth|Embalm|Eternalize|Disturb|Aftermath)\b|MayPlay\$[^\n]*Graveyard|AffectedZone\$ Graveyard",
    "scavenge": r"\bK:Scavenge\b",
    "recursion": r"Origin\$ Graveyard[^\n]*Destination\$ (Hand|Battlefield)",
    "land_recursion": r"Origin\$ Graveyard[^\n]*(Land|ChangeType\$ Land)|ValidTgts\$ Land[^\n]*Origin\$ Graveyard",
    "exile_cast": r"MayPlay\$ True[^\n]*|Destination\$ Exile[^\n]*RememberChanged[^\n]*\n[^\n]*MayPlay|\bK:Foretell\b|\bK:Plot\b",
    "untap": r"DB\$ Untap|AB\$ Untap|\bK:Inspired\b|Cost\$[^|]*\bQ\b",
    "tap_opponent": r"(DB|AB|SP)\$ Tap[^\n]*ValidTgts\$[^\n]*(OppCtrl|Creature\b)",
    "tapped_trigger": r"Mode\$ Taps\b|Mode\$ BecomesTapped",
    "artifact_tokens": r"TokenScript\$ c_a_(treasure|clue|food|blood|map|powerstone|thopter|servo|construct|junk|incubator|gold)",
    "treasure": r"c_a_treasure",
    "clue_case": r"c_a_clue|Types:Enchantment Case|\bInvestigate\b",
    "sacrifice_outlet": r"Cost\$[^|]*Sac<1/(Creature|Artifact|Permanent|Token)",
    "counters_proliferate": r"\bProliferate\b|MultiplyCounter",
    "station": r"\bK:Station\b|Station\b",
    "morph_facedown": r"\bK:(Morph|Megamorph|Disguise)\b|\bManifest\b|\bCloak\b",
    "dungeon_initiative": r"\bVenture\b|\bInitiative\b|TakeInitiative",
    "alt_win": r"DB\$ WinsGame|SP\$ WinsGame|AB\$ WinsGame|\bWinsGame\b",
    "scry_surveil_payoff": r"Mode\$ Scry|Mode\$ Surveil",
    "aura_on_opponent": r"Types:Enchantment Aura[\s\S]*AILogic\$ Curse|K:Enchant creature[\s\S]*IsCurse",
    "theft_control": r"\bGainControl\b|ExchangeControl",
    "gift_donate": r"\bK:Gift\b|DB\$ GainControl[^\n]*NewController\$ Targeted|Donate",
    "combat_damage_trigger": r"Mode\$ DamageDone[^\n]*CombatDamage\$ True[^\n]*ValidSource\$ (Card.Self|Creature.YouCtrl)",
    "cost_reduction": r"Mode\$ ReduceCost",
    "repeat_cast_copy": r"DB\$ CopySpellAbility|\bK:Storm\b|\bK:Replicate\b",
    "prison_detain": r"\bDetain\b|Mode\$ CantAttack|Mode\$ CantBeActivated|\bK:Tax\b",
    "lands_matter": r"Mode\$ ChangesZone[^\n]*ValidCard\$ Land|\bLandfall\b|AB\$[^\n]*Cost\$[^|]*\bT\b[^\n]*\n?Types:[^\n]*Land",
}
COMPILED = {k: re.compile(v) for k, v in MECHANICS.items()}


def key(name):
    """lower case, accents dropped: decklists write Lim-Dul for Lim-Dûl"""
    return unicodedata.normalize("NFKD", name.strip().lower()).encode("ascii", "ignore").decode()


def card_index():
    """card name (lower case, front face) -> script text"""
    idx = {}
    for path in glob.glob(os.path.join(FORGE, "cardsfolder", "**", "*.txt"), recursive=True):
        with open(path, encoding="utf-8", errors="replace") as f:
            text = f.read()
        m = re.search(r"^Name:(.+)$", text, re.M)
        if m:
            idx[key(m.group(1))] = text
        for alt in re.findall(r"FlavorName:(.+)$", text, re.M):  # Universes Within names (Baldin = E. Honda)
            idx.setdefault(key(alt), text)
    return idx


def parse_deck(path):
    """(name, commanders, [(count, card)]) of a Forge .dck file or a plain decklist."""
    name, commanders, cards, section = os.path.splitext(os.path.basename(path))[0], [], [], "main"
    with open(path, encoding="utf-8", errors="replace") as f:
        for raw in f:
            line = raw.strip()
            if line.startswith("//") and line[2:].strip().lower() in ("commander", "commanders"):
                section = "commander"  # the "// Commander" heading of a plain decklist
                continue
            if line.startswith("//") and section == "commander":
                section = "main"  # any other heading ends the commander section
                continue
            if not line or line.startswith("#") or line.startswith("//"):
                continue
            if line.startswith("Name="):
                name = line[5:]
                continue
            if line.startswith("["):
                section = line.strip("[]").lower()
                continue
            if line.lower().rstrip(":") in ("commander", "deck", "mainboard", "main", "sideboard"):
                section = line.lower().rstrip(":")
                continue
            m = re.match(r"^(\d+)x?\s+(.+)$", line)
            if not m:
                continue
            card = re.split(r"\||\s\(|\s\[", m.group(2))[0].strip()
            card = card.split(" // ")[0].rstrip("+")  # Forge marks some precon cards with a trailing +
            if section == "commander":
                commanders.append(card)
            if section not in ("sideboard", "metadata"):
                cards.append((int(m.group(1)), card))
    return name, commanders, cards


def profile(path, idx):
    name, commanders, cards = parse_deck(path)
    counts = {k: [] for k in MECHANICS}
    missing = []
    for n, card in cards:
        text = idx.get(key(card))
        if text is None:
            missing.append(card)
            continue
        if re.search(r"^Types:.*\bBasic\b", text, re.M):
            continue
        for k, rx in COMPILED.items():
            if rx.search(text):
                counts[k].append(card)
    return {"deck": name, "file": os.path.relpath(path, ROOT), "commanders": commanders,
            "cards": sum(n for n, _ in cards), "missing": missing,
            "mechanics": {k: v for k, v in counts.items() if v}}


def main(argv):
    top = None
    if argv and argv[0] == "--top":
        top, argv = argv[1], argv[2:]
    idx = card_index()
    files = sorted(glob.glob(os.path.join(FORGE, "quest", "commanderprecons", "*.dck"))) + argv
    decks = [profile(p, idx) for p in files]
    if top:
        ranked = sorted(decks, key=lambda d: -len(d["mechanics"].get(top, [])))[:12]
        for d in ranked:
            cs = d["mechanics"].get(top, [])
            print(f"{len(cs):3d}  {d['deck']}  ({', '.join(d['commanders'])}): {', '.join(cs[:8])}")
        return
    out = os.path.join(ROOT, "research", "results", "deck-mechanics.json")
    with open(out, "w") as f:
        json.dump(decks, f, indent=1)
    custom = [d for d in decks if not d["file"].startswith("vendor")]
    for d in custom:
        print(f"{d['deck']}: {d['cards']} cards, {len(d['missing'])} not in Forge {d['missing'][:5]}")
    print(f"{len(decks)} decks -> {os.path.relpath(out, ROOT)}")


if __name__ == "__main__":
    main(sys.argv[1:])
