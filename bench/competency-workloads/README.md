# Competency workloads

Decks chosen because they use one mechanic often (from `scripts/deck-mechanics.py`), not because they are typical. They feed the card probe (`CardProbeTest`) and targeted games, not the tournament benchmark.

| Deck | Mechanics it exercises |
|---|---|
| Merciless Rage [C19] [2019] | madness, discard |
| Mystic Intellect [C19] [2019] | flashback, retrace, graveyard casting |
| Revenant Recon [MKC] [2024] | self-mill, surveil |
| Plunder the Graves [C15] [2015] | recursion, sacrifice (Meren) |
| Desert Bloom [OTC] [2024] | land recursion, landfall |
| Deadly Disguise [MKC] [2024] | disguise, morph, manifest |
| Faceless Menace [C19] [2019] | morph (Kadena) |
| Deep Clue Sea [MKC] [2024] | Clues, Cases |
| Dungeons of Death [AFC] [2021] | venture, initiative |
| Counter Intelligence [EOC] [2025] | counters, proliferate, Darksteel Reactor |
| Corrupting Influence [ONC] [2023] | proliferate, poison |
| Federation Fleet [TRC] [2026] | station |
| Food and Fellowship [LTC] [2023] | artifact tokens |
| Urza's Iron Alliance [BRC] [2022] | artifacts, tapping artifacts |
| Grand Larceny [OTC] [2024] | theft, casting from exile (Gonti) |
| Political Puppets [COM] [2011] | gifting, ownership (Zedruu) |
| Spirit Squadron [VOC] [2021] | tapping opponents' creatures |
| Peace Offering [BLC] [2024] | alternative wins |

Custom decks: add an entrant `{"name": "...", "kind": "list", "list": "1 Card Name\n..."}`, with a `[Commander]` line first. `scripts/deck-mechanics.py FILE...` checks a decklist first: it reports the cards Forge has no script for and what the deck exercises.

Probe the workloads in a prepared state (one state per run, each run under five minutes):

    cd engine && mvn -q -o test -Dtest=CardProbeTest -Dbench.probe=$PWD/../bench/competency-workloads/config.json \
        -Dbench.probe.state=graveyard -Dbench.probe.out=$PWD/../runs/probe-graveyard.tsv

States: `rich` (default: lands, a creature, opponents with creatures), `starved` (two lands), `fullhand`, `emptyhand`, `graveyard` (a stocked graveyard), `artifacts` (artifacts and tokens on the battlefield), `threat` (an opponent with a big attacker). Baselines are in `research/results/probe/`.

What each capability's status is (recognized, evaluated, executed, reproduced, corrected) is tracked in `research/competency-matrix.json`.
