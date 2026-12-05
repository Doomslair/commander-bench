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

Custom decks (`custom.json`): the decklists in `decks/custom/` (`// Commander` and `// Main` headings, `N Card` lines), each checked with `scripts/deck-mechanics.py FILE...`. That script reports the cards Forge has no script for, and what the deck exercises. All sixteen have no unsupported cards:

| Deck | Mechanics it exercises |
|---|---|
| anje-full-madness | madness, discard outlets |
| merieke-tap-to-kill | tap abilities, untappers, pingers, Loran |
| tazri-sniper-division | pingers, tap abilities |
| alaundo-apocalypse-engine | untap engines, time counters, eldrazi |
| jaheira-industrial-arms | artifacts, equipment, tokens |
| kadena-face-down | morph, manifest, cloak, disguise, foretell |
| necrobloom-dredge-landfall | dredge, land recursion, landfall |
| acererak-endless-dungeon | venture, initiative, cost reduction, recasting the commander |
| kenrith-oops-all-cases | Cases, Clues, Detectives, alternative wins |
| omnath-fetch-landfall | fetch lands, landfall, extra land drops |
| felix-combat-damage | evasion, combat-damage triggers |
| hylda-freeze-and-seize | tapping opponents' creatures (Hylda triggers), Willbreaker theft, untap engines |
| eriette-bewitching-coven | Auras cast on opponents' permanents (Eriette theft), curses, enchantress draws |
| baylen-clockwork-tokens | token makers, token doublers, populate, untap engines |
| kilo-charge-counter-reactor | station, charge counters, proliferate on tap (Kilo), untappers, Darksteel Reactor |
| minstrel-oops-all-lands | lands only: Gates (Maze's End), Towns, Field of the Dead, land tutors, channel |

Rebuild the config after adding a decklist: `scripts/deck-config.py decks/custom/*.txt > bench/competency-workloads/custom.json` (settings are copied from `config.json`). The same script turns any list of cards into a probe config: one deck, a commander, then one line per card.

Probe the workloads in a prepared state (one state per run, each run under five minutes):

    cd engine && mvn -q -o test -Dtest=CardProbeTest -Dbench.probe=$PWD/../bench/competency-workloads/config.json \
        -Dbench.probe.state=graveyard -Dbench.probe.out=$PWD/../runs/probe-graveyard.tsv

Abilities that wait for an opponent's end step (Forge's draw and token logic) need `-Dbench.probe.turns=4`. To compare a setting on and off, probe with `-Dbench.probe.threads=1`: with four threads (the default) a few cards' verdicts change from run to run.

States: `rich` (default: lands, a creature, opponents with creatures), `starved` (two lands), `fullhand`, `emptyhand`, `graveyard` (a stocked graveyard), `artifacts` (artifacts and tokens on the battlefield), `threat` (an opponent with a big attacker). Baselines are in `research/results/probe/`.

What each capability's status is (recognized, evaluated, executed, reproduced, corrected) is tracked in `research/competency-matrix.json`.
