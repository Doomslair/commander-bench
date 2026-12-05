# AI competency: baseline, budget and changes

This is the evidence record for making Forge's AI a better pilot for Commander decks within a fixed performance budget. It holds the fixed reference build, the budget ledger, what Forge already has, the audit, the fixtures, and one acceptance record per change. Performance work up to this point is in [FORGE_EVALUATION.md](FORGE_EVALUATION.md).

## M0: the fixed reference

**Build.** Commit 7a715ab: Forge at 154fbc3c with patches 0001–0028, the bench's default tournament settings (AI profile Default, flagged cards played, Flat Monte Carlo off), JDK 21, `-Xmx6g -XX:+UseParallelGC`, 4 game threads on the 4-vCPU benchmark VM. Every later change is measured against this build. Comparing only with the change's own parent would let the overhead pile up unseen.

| workload | reference | same-build repeat |
|---|---|---|
| 200-game tournament suite (`bench/speed-suite-tournament.json`): summed game time | 2,436.5 s | 2,376.7 s (−2.5%), 200 of 200 games identical |
| tournament suite: wall time | 609.7 s | 594.5 s |
| tournament suite: median / P90 / P95 / P99 / worst game | 8.7 / 18.3 / 33.0 / 54.0 / 219.6 s | 8.2 / 19.6 / 31.1 / 53.3 / 221.1 s |
| 22-game suite: ordinary / expensive / pathological / all (summed) | 108.0 / 229.2 / 209.2 / 546.3 s | |
| 22-game suite: wall time | 138.7 s | |
| heap after collection, 4 games at once (22-game suite) | median 1,308 MB, P95 2,105 MB, max 2,247 MB | |

The same build ran 2.5% faster the second time. Earlier sequential runs differed by up to 6%. So a time difference under about 5% between two tournament runs is not evidence. Small effects are measured with builds side by side (`scripts/ab.sh`) or by repeated runs.

**Budget** (from the project plan; cumulative against the reference above, not per change):

| metric | target | ceiling | at the reference |
|---|---|---|---|
| tournament suite wall time | +5% | +10% | 610 s → 640 s / 671 s |
| ordinary games, summed | +3% | +5% | 108 s → 111 s / 113 s |
| expensive games, summed | +5% | +15% | 229 s → 241 s / 264 s |
| P95 game | +10% | +20% | 33 s → 36 s / 40 s |
| memory per concurrent game | +5% | +15% | ~330 MB median (1,308 MB / 4) |
| network requests during simulation | 0 | 0 | 0 |

A change that alters games also changes how long they are, for better or worse. Each record below gives both: the time of the games that played the same (the cost of the change itself) and the time of all games (what a tournament pays).

## M0: what Forge already has

Forge at this commit has a large planning layer in `forge-ai/.../simulation` (about 33,000 lines):

- a combo catalogue (`res/lists/ai-combos.txt`, 79 combos, mostly Vintage, Legacy and Modern);
- `ComboPlan`, `DeckPlan` and `CommanderPlan`, which read a deck once;
- `AntiCombo`, combo-aware threat weights for removal targets;
- `ComboAssembly`, deliberate assembly of a combo;
- `LoopRunner` and about 16 loop plans (Heliod and Ballista, Melira and Redcap, mana loops, storm, Doomsday, ...);
- `ManaSacrifice`, worth-it checks for sacrifice mana such as Phyrexian Tower and Ashnod's Altar.

**Almost all of it runs only when Flat Monte Carlo is on** (`AiController`: `if (flatMc) { ... LoopRunner.next ... ComboAssembly.next ... }`). The bench keeps Flat Monte Carlo off, because its budget is wall-clock time (450 ms per decision, 2 s per turn), which makes games depend on machine load. So the tournament pilot has none of this. `ManaSacrifice` and the flagged-card handling (patch 0004) do apply.

None of the catalogued combos or loop plans covers a Commander token and counter engine such as Ghave with Ashnod's Altar and Doubling Season.

## M0: audit

**Flagged scripts.** Recount at this build: 2,423 scripts are tagged `AI:RemoveDeck:All` (as before) and 2,383 are tagged `AI:RemoveDeck:Random`. The bench plays them (patch 0004, `aiPlaysFlaggedCards`).

**Card usage in the 200-game tournament** (`scripts/card-usage.py runs/tsuite-0028`, 16 decks, 50 games each): of 988 nonland cards, 36 were never cast or activated:

- 6 of 44 cards flagged `All` (14%), 1 of 42 flagged `Random`, 29 of 902 unflagged (3%);
- never-used cards include Fire Covenant, Call the Coppercoats, Hunter's Insight, Biomass Mutation, Commander's Insight and The Mimeoplasm.

A card never drawn is also never cast, so these are leads to check with fixtures, not proven failures. Cards used only for mana are not in the saved logs.

The conclusion of the audit: on these decks, single cards the AI ignores are a small part of the problem. The fixtures below show the larger one: pieces that are each played, but never together.

## M0: competency fixtures

`engine/src/test/java/bench/Fixture.java` sets up a four-player Commander game in Forge's puzzle format (`GameState`: `p0battlefield=Ghave, Guru of Spores|Counters:P1P1=5;Ashnod's Altar;...`). Forge's AI then plays it with the tournament's settings for a given number of turns, and the test reads the log and the board. Two details:

- The state is applied on the fixture's own game thread. `GameState.applyToGame` hands the work to a Forge game thread when called from any other thread, where it ran alongside the game loop and corrupted the view tracker.
- A player the state gives no commander gets a fresh commander effect. Otherwise a copy of the game (`GameCopier`) can't find the old one.

**The Ghave family on the reference build** (`EngineFixturesTest`; P0's main phase, five lands, P0's turn and P1's turn played):

| board | what the stock AI did |
|---|---|
| Ghave with 5 counters | attacked with Ghave; at P1's turn turned 4 counters into Saprolings (as many as its lands paid for) |
| + Ashnod's Altar | the same: never sacrificed to the Altar, never used Ghave's second ability |
| + Doubling Season | the same, with doubled tokens |
| all three (an unbounded engine) | the same 4 activations |
| all three + Mirkwood Bats (an unbounded drain: a win) | 4 activations, opponents at 32/25/32, then passed |

## Change 1: finite resource engines (`ResourceEngine`, setting `aiEngines`)

**What it does.** On its own main phase with an empty stack, an AI seat looks for a repeatable cycle among its activated abilities, and plays it when it finds one.

- **Candidates:** abilities that make creatures (tokens) or put +1/+1 counters, and abilities that sacrifice a creature. Their costs may only be generic mana, +1/+1 counters, or sacrificing another creature. Abilities with sub-abilities, targets other than a counter target, or activation limits are excluded. With no sacrifice ability, or no maker, nothing is done.
- **Measurement:** each candidate is played once in a copy of the game (`GameSimulator`), paid from added floating mana. The change in mana, creatures, +1/+1 counters, opponents' life and own life is read off. A sacrifice ability is measured after the best maker has made fodder in the same copy. Measurements are redone only when the non-token permanents change, or tokens appear or run out.
- **Cycle:** the smallest combination of up to 3 plays of each of up to 7 abilities whose net change costs nothing and gains something. A cycle that drains opponents is preferred, at the smallest number of plays. Nothing about any card is hardcoded: Ghave is found by what its abilities do in the copy.
- **Execution:** each step is a real, legal activation chosen through the ordinary `chooseSpellAbilityToPlay`, paid by Forge's own payment code. Opponents get priority after each one, as usual. A sacrifice step only ever sacrifices a token.
- **Finite demand:**
  - A draining cycle runs until the opponents are dead, and is dropped as soon as a round drains nothing.
  - Any other cycle runs at most 8 rounds per turn (it grows the board, and there is no outlet to aim it at).
  - At most 300 engine steps per turn, under the bench's 500 actions per turn.
  - A plan that can't take its next step (a piece removed, mana gone) is dropped for the rest of the turn.
- **Off by default** at the time (on since change 7). `aiEngines` is set per tournament, pod or goldfish config, or with `-Dbench.engines=...`, and is recorded in the run's config.

**Fixtures** (`EngineFixturesTest`, P0's turn and P1's turn):

| board | engines off | engines on |
|---|---|---|
| Ghave (5 counters) + Altar + Doubling Season + Mirkwood Bats | 4 activations, opponents at 32/25/32 | cycle "2× Ghave tokens, 2× Altar, 1× Ghave counter" (net +1 mana, +1 creature, 7 life lost by opponents); 18 activations; all three opponents at 0 in P0's turn, without combat |
| Ghave + Altar + Season (no outlet) | 4 activations, 9 creatures | 8 bounded rounds: 28 activations, 20 creatures, then the normal AI |
| Ghave alone, + Altar, + Season | as stock | as stock: no cycle, so the normal AI decides |
| Ghave with 1 counter | | no cycle; the last counter is not spent |
| the drain board with tapped lands | | the plan can't start and is dropped |
| P1 holds Nature's Claim | | P1 destroys Doubling Season in response; the plan is dropped and P0 goes on with the normal AI |

**In the tournament.**

1. **First run** (`tsuite-eng1`): 16 of 200 games ended in an error, the copy failure fixed by patch 0029 below.
2. **Second run** (`tsuite-eng2`, with 0029): no errors, but 36 of 200 games played differently from the reference. In most of them the engine never played anything. Measuring abilities in a copy runs the AI's decisions there, and those drew from the game's random stream, so every later random choice shifted.
3. **The fix:** the measurement now uses a random stream of its own, and the game's stream is restored afterwards.
4. **The 36 games again:** 33 play exactly as with engines off.
   - The other 3 are the games where the engine ran a cycle, all in the Ghave deck: Slimefoot + Ashnod's Altar + Doubling Season as a drain, and Ghave with Ashnod's or Phyrexian Altar.
   - In one of them, the Ghave deck now wins on turn 39 (the reference game: Enhanced Evolution won on turn 59). In the other two, the winner is the same.
   - Several plans were dropped right after they were found: no step of the cycle could be paid at that moment (lands tapped, no token yet). That is the next thing to improve, not a rules risk: a dropped plan leaves the turn to the normal AI.

**Acceptance record: change 1** (`runs/tsuite-eng3`, the whole tournament suite with engines on, against the reference):

| item | result |
|---|---|
| games identical to the reference | 197 of 200; the other 3 are the games where a cycle ran |
| outcomes | 1 winner changed (the Ghave deck's win above); deck points p = 1.00 |
| errors | 0 |
| time of the 197 identical games | +5.6% summed; wall time 610 s → 637 s (+4.5%). Sequential runs of one build differ by up to 6%, and the previous engines-on run measured −8%: the engine's own cost is below what this run can resolve |
| memory | measurement copies are made only on boards with both a sacrifice ability and a maker, at most once per board change |
| determinism | same build, same seed, same game (measurements on their own fixed-seed stream) |
| network | none |
| decision | **off by default.** It changes 3 games in 200 in this field (one deck has the pieces). It stays a recorded setting (`aiEngines`) for fields with engine decks, until the dropped plans are fixed and a field with more engine decks is measured |

## Change 2: combo-aware removal targets (patch 0030, setting `aiComboTargeting`)

**What Forge had.** The two card Commander combos Forge ships for deck brackets (`commander-bracket-combos.txt`, 2,176 pairs, plus `ai-commander-combos.txt`) and the catalogue lines were read only by the Flat Monte Carlo layer. The normal AI's removal chooser (`ComputerUtilCard.getBestRemovalTargetAI`, used by destroy, exile, bounce and damage) ranked targets by stats and a few static and trigger bonuses.

**Change** (`Game.AI_COMBO_TARGETING`, `ComboTargeting`):

- An opponent's permanent in a combo that the same opponent has assembled on the battlefield gets +1000, above any creature's evaluation, and the removal is used now (`useRemovalNow`), whatever the piece's own stats.
- A piece of a combo of three or more cards that is one card short gets +300, and the normal hold logic still decides.
- A lone piece gets nothing: most staples (Sol Ring, Ashnod's Altar, Doubling Season) are a piece of some pair, and aiming every removal at them would be worse play.
- Three Ghave engine lines added to `ai-combos.txt`.
- Cost: a name index built once. Per removal decision, nothing is computed for a candidate in no combo.

**Fixtures** (`ComboTargetingFixturesTest`; P0 holds Beast Within, P1 has Craterhoof Behemoth and the pieces):

| P1's board | stock AI | combo targeting |
|---|---|---|
| Ghave (1 counter) + Ashnod's Altar + Doubling Season | Craterhoof Behemoth | Doubling Season |
| Exquisite Blood + Sanguine Bond | Craterhoof Behemoth | Exquisite Blood |
| Ashnod's Altar alone | Craterhoof Behemoth | Craterhoof Behemoth |

**Acceptance record: change 2** (`runs/full-combo1`, the 22-game suite; the 200-game run was stopped to keep checks under 5 minutes):

| item | result |
|---|---|
| games identical to the reference | 21 of 22 |
| the changed game | Enhanced Evolution's Krosan Grip broke the Ghave deck's Ghave + Phyrexian Altar + Doubling Season instead of casting a creature. The winner changed from Enhanced Evolution to Blight Curse |
| time of the 21 identical games | −1.0% summed; wall time 138.7 s → 134.8 s |
| decision | **off by default** for now: 1 changed game is not evidence of better play. Next evidence: a tournament subset that holds the games where it fires |

## Change 3: engines that start, wait, convert and answer demand (`ResourceEngine` v2, setting `aiEngines`)

**Why.** In the first engines-on tournament the planner acted in 3 of 200 games. Most plans it found were dropped at their first step: the round began with a step that the board couldn't pay for at that moment (lands tapped, no token yet), even when another order could start. Boards with no closed cycle (Ghave and an Altar without Doubling Season) were left alone, though each counter converts to mana, a token and drain.

**What changed** (all in `engine/src/main/java/bench/ResourceEngine.java`; no Forge patch):

- **Feasibility before starting.** Each step's needs are read from its cost parts: mana, counters to remove, a creature to sacrifice. The resources on the board are counted the same way: pool, untapped free mana sources, tokens, and counters not keeping a creature alive. A cycle starts only if a greedy simulation in that resource space can complete a round. The simulation picks any order that can be paid, so the fodder goes to the Altar first when the lands are tapped. Up to 16 cycles are kept, in preference order, and the first feasible one starts.
- **Waiting instead of dropping.** When no cycle can start, the planner remembers the resources and the demand it saw. It does no work until either changes (a token appears, lands untap, a spell is drawn). It is not disabled for the turn. A step that can't be taken mid-round (a piece destroyed in response) ends the round and counts a stall. After 3 stalls in a turn, it stops for that turn.
- **Demand instead of a round count.**
  - A draining cycle runs until the opponents are dead, and stops at once when a round drains nothing.
  - A cycle that makes mana runs only when a spell in hand can't be paid for: its mana value, plus X equal to the smallest opponent's life for an X spell. It runs until the spell can be paid (pool plus untapped sources), not beyond. The spell's colored sources are held back from paying the cycle's generic costs (Forge's own `HELD_MANA_SOURCES_FOR_NEXT_SPELL`), so the {B}{B} of Exsanguinate survives.
  - A cycle that only grows the board keeps the 8-round bound. Nothing else asks for tokens or counters, so that bound is the safeguard against generating without use.
  - The per-turn cap of 300 steps is unchanged.
- **Finite conversions.** When the normal AI passes with no cycle running, the planner looks for a finite sequence: drain steps whenever they can be paid, and makers only when a drain needs fodder. It plays the sequence when it is lethal. Otherwise it plays the longest beginning of it that drains and keeps the tokens and counters the turn started with. Ghave keeps its counters, and only spare mana is spent. A non-lethal conversion runs only in the second main phase: in the first, the normal AI keeps mana for combat and main 2. The tournament showed this (below).
- Each step is still one ordinary, legal activation, revalidated before it is played, with priority passed as usual.

**Fixtures** (`EngineFixturesTest`, 11 tests, 12 s):

| board | engines off | engines on |
|---|---|---|
| Ghave + Ashnod's Altar + Mirkwood Bats, no Season, opponents at 8 | 1 opponent dead | finite conversion, lethal: 3 opponents dead; Ghave kept |
| the same at 40 life | opponents at 36/29/36 | only spare mana converted, in main 2 (a counter to a Saproling and back): 30/30/23; Ghave's counters not below the stock AI's |
| Ghave + Altar + Season + Bats, all lands tapped, one Saproling | | starts with the Saproling to the Altar; 3 opponents dead |
| Ghave + Altar + Season, Exsanguinate in hand, 3 Swamps, opponents at 10 | Exsanguinate for X=3 | cycle runs for the missing mana, Swamps held back; Exsanguinate for X=10, 3 opponents dead |
| the 7 boards of change 1 | | unchanged results |

**Engine-heavy benchmark** (`bench/speed-suite-ghave.json`): the 48 tournament-suite games in which the Ghave deck has a seat and that take under 60 s (all 3 games change 1 altered are in it). Run with engines on and with engines off, on the same machine, one after the other (`runs/ghave-off`, `runs/ghave-eng-v3`):

| item | result |
|---|---|
| games changed | 7 of 48 (change 1: 3 of the whole 200) |
| Ghave deck | 10 → 13 wins, 57 → 62 points (no significance claimed; p = 0.25 for the field) |
| time, games that ended the same way | −0.8% summed (median ratio 0.97): no measurable cost |
| determinism | a second engines-on run: 48 of 48 games identical |
| errors | 0 |
| what the main-2 rule fixed | the first run had conversions in main 1. In game 35/0 the Ghave deck spent its mana before combat and lost the turn-27 win it has with engines off. With the rule, the game is won on turn 27 again |

**22-game suite, engines on** (`runs/eng-v2`, before the main-2 rule): 21 of 22 same winner; wall time 138.7 s → 123.0 s against the reference (noise); 0 errors.

**Decision:** stays **off by default**, as a recorded setting. In a field with engine decks it is a clear gain at no measured cost. The default for the M0 field waits for the combined-budget run (item 11).

## Change 4: what discovery costs, and what was cut

**Measured.** Speed reports now carry the engines' own cost when the setting is on ("Resource engines: ..." in `speed.txt`, `engineCost` in `speed.json`): gate calls and time, measurements, game copies, copying time, measuring time and planning time. On the Ghave subset (48 games, 630 s of game time), before this change:

| part | cost |
|---|---|
| gate (finding candidate abilities on each own main-phase priority) | 12,978 calls, 0.3 s |
| measurements (a board measured) | 296, 34.5 s in all (5.5% of the games' time) |
| of which copying the game | 669 copies, 14.8 s (22 ms each) |
| playing the abilities in the copies | about 20 s |
| planning (cycles, feasibility, finite plans) | 0.06 s |

Measurement is the whole cost; the rest is noise.

**Kept:**

- **A narrower signature.** A board was measured again whenever any permanent of any player changed, by name: a land drop by an opponent was enough. Now the signature holds only what a measurement can depend on: the candidate abilities' own cards, and every permanent, of any player, with a trigger, a static ability or a replacement effect (Doubling Season, Mirkwood Bats, Torpor Orb). Cards are keyed by id, so a card that left and came back is a new one. Plus whether there are tokens.
- **Result:** 296 → 252 measurements, 669 → 575 copies, 34.5 s → 28.2 s. All 48 games are identical to the run before the change.
- **The verification switch** `-Dbench.engines.verify=true` audits the signature. When a measurement is reused (the signature unchanged), the board is measured anew at doubling intervals and every difference is printed. Over the subset, 11 reuses differed:
  - Amounts that scale with the board (a "counter on each creature" trigger: 9 counters measured, 11 now). The planner uses those amounts only as gains, so a stale amount can't start a wrong cycle.
  - The last counter on Ghave: the remove-counter ability is no longer payable. The planner checks payability before each step anyway.
  - A bug in the drain metric, below.
- **Fixed: the drain metric.** The drain was read as the change in the smallest opponent life total. When the measured play killed the opponent with the least life, that total jumped to the next one's: −9, −16, −18 in the audit. A drain about to win read as a gain for the opponents. It is now the smallest loss among the opponents alive before the play, and a dead opponent counts as having lost all their life. Test `drainThatKillsAnOpponentIsStillADrain`. No game of the subset changed.

**Tried and rejected:**

| idea | result | why rejected |
|---|---|---|
| keep measurements across turns, by signature (8 boards) | 252 → 248 measurements; game 6/0 changed | the audit showed reused measurements are stale across turns (amounts that scale with the board). It saved 2% of the measurements |
| measure all of a board's abilities in one copy | 669 → 334 copies (−28% measuring time), but 3 games changed | earlier plays in the shared copy change later readings: drains bring an opponent near death, new tokens raise per-creature amounts. Made exact (a fresh copy after any drain or new creature), it saved 4% of the copies: not worth the code |

**Where the remaining cost is.** About 110 ms per measured board: a full `GameSimulator` copy per ability (22 ms) plus playing it with Forge's AI payment and stack resolution. Cutting it further needs measurement without a copy: reading what an ability does from its script, which replacement effects and triggers make hard. Or a copy of only the relevant parts of the game. Neither is attempted: with engines on, the unchanged games of the subset differ from engines off by −0.8% to +3%, within same-machine noise.

## Change 5: offline combo knowledge and deck-aware seats (patch 0032, setting `aiDeckKnowledge`)

**Commander Spellbook.**

- **Source:** the bulk export `https://json.commanderspellbook.com/variants.json`, 773 MB, 127,711 combo variants. Snapshot used here: Spellbook 7.4.4, exported 2026-12-04T22:13Z, sha256 `f4979cb1…`.
- **Licensing:** the backend and site repositories are MIT licensed, but that license covers their source code. No page we could read states a license for the combo data (the site's own about and terms pages could not be reached from this environment). So the data is **not committed**:
  - `scripts/spellbook-snapshot.py` converts a downloaded export into `data/spellbook/variants-<version>.tsv.gz`: 3 MB, git-ignored, byte-for-byte reproducible from the same export.
  - `data/spellbook/SNAPSHOT.json` (committed) pins the version, export timestamp and sha256.
  - Without the snapshot file, the bench uses Forge's catalogue only, and every run's record says which.
  - Before committing Spellbook data, ask its maintainers or check the site's terms.
- **Kept:** 125,826 variants, those with status OK and legal in Commander. Each is one line: cards with their zones and must-be-commander flags, generic requirements, produced features, and a kind read from the features:

  | kind | variants | from features such as |
  |---|---|---|
  | win | 24,624 | "Win the game", "loses the game", infinite damage, lifeloss or opponent mill |
  | lock | 6,833 | "Lock", "Infinite turns", opponents skip their untap steps |
  | mana | 33,602 | infinite mana of some kind |
  | resource | 60,767 | everything else: tokens, counters, triggers |
- **No network at runtime:** the bench never downloads anything. Refreshing the snapshot is a manual step and a new pin.

**Per deck** (`DeckKnowledge`):

- **Which combos:** a deck's list holds only the combos all of whose cards are in the deck. A card that must be the commander counts only when it is the commander. It merges Forge's catalogue (`ai-combos.txt`, the Commander pairs; each slot keeps every alternative the deck has) and the Spellbook variants. Combos with the same cards are listed once, at their strongest kind.
- **Left out:** Spellbook variants with a generic requirement ("a sacrifice outlet"), 6,890 of them. Which card fills a requirement can't be checked by name.
- **Cost and caching:** computed once per deck version and knowledge source, 6–50 ms per deck. Kept in `runs/deck-combos/v2_<source>/<deck hash>.tsv`. The source key holds the catalogue hash and the snapshot's version and export hash, so a new snapshot or catalogue never reuses an old list.
- **The M0 field:** 13 of the 16 decks have no combo at all. Blight Curse and Draconic Rage have 2 each. The Ghave deck has 23: 7 win, 6 mana, 10 resource, including several Forge's catalogue lacks (Ghave + Ashnod's Altar + Primal Vigor). Item 10's engine-heavy population is needed to exercise this.

**In the game** (patch 0032):

- `Game.AI_DECK_COMBOS` carries a `DeckCombos`: each player's combos, by player id, indexed by card name. Every seat gets the same object (open decklists for everyone), and game copies share it.
- `ComboTargeting` (change 2) weighs an opponent's permanent by the combos of that opponent's own deck, instead of every catalogued pair. A piece of a combo the opponent's deck can't make gets nothing.
- Imported combos are candidate information: they only weight a choice that Forge's rules then carry out.
- **Recorded:** a tournament's or pod's config records `aiInformationAccess`, for example "open decklists; Forge catalogue 618c8c17 + Commander Spellbook 7.4.4 (export f4979cb1517b, 118936 combos)", or "none". Speed reports print it.

**Fixtures** (`DeckKnowledgeTest`):

| test | result |
|---|---|
| the combos of each tournament deck, computed twice and read back from the cache | identical lists; the Ghave deck lists Ghave + Ashnod's Altar |
| P1: Ghave (1 counter) + Ashnod's Altar + Doubling Season + Craterhoof Behemoth; P0 holds Beast Within. Combo in P1's deck knowledge | Doubling Season destroyed |
| the same board, the combo not in P1's deck | Craterhoof Behemoth destroyed (the pieces are a 1/1 and two staples) |

**22-game suite, combo targeting + deck knowledge** (`runs/full-combo-deck2`, against combo targeting alone):

- 21 of 22 games identical; wall time 134.8 s → 122.1 s (noise).
- The changed game, 6/0: Enhanced Evolution's Krosan Grip now hits Primal Vigor, a piece of Ghave + Ashnod's Altar + Primal Vigor. Spellbook lists that combo, it was assembled, and Forge's catalogue doesn't have it. Before, the Grip hit Phyrexian Altar, a piece of a catalogued combo one card short.

**Decision:** off by default, with combo targeting (change 2), until item 7 weighs the kinds (a resource loop is not a win) and the engine-heavy population measures it.

## Change 6: threat weights by kind, and combo-completing counters (patch 0033, with `aiComboTargeting`)

**Weights.** Still a score added to Forge's removal-target evaluation, looked up by card name. A piece's bonus is that of the best combo it is in, never a sum, and the board is read afresh each time: a piece that leaves takes its combos' bonuses with it.

| combo of the opponent's (own deck, with `aiDeckKnowledge`; else the catalogue) | assembled on the battlefield | one card short (3+ cards) |
|---|---|---|
| win or lock | +1000, and the removal is used now | +300 |
| unbounded mana | +250 | +75 |
| other unbounded resources (tokens, counters, triggers) | +50 | +15 |
| a lone piece, or a two card combo with one card out | 0 | 0 |

- **Why these sizes:** a resource loop with no outlet is a tie-breaker among permanents of similar value, so an independently lethal creature stays the better target. Craterhoof Behemoth evaluates at 266; Primal Vigor, a piece of Ghave + Ashnod's Altar + Primal Vigor, at 200. Unbounded mana usually finds an outlet, so it is about a big creature's worth.
- **Thin margin:** the Behemoth wins at +50 by 16 points. These are judgment values checked by the fixtures' ordering, not tuned weights.
- **Catalogue only:** without deck knowledge every combo is a win or a lock, as in change 2, so those choices are unchanged.

**Counterspells.** Forge's counter AI counters by mana value: always from 3, 75% at 2, 30% at 1. Now a permanent spell that would complete an opponent's win or lock combo is always countered: every other card of the combo must be on that player's battlefield. The random draws are made first either way, so the random stream doesn't change. Spells that win from the stack or another zone (Thassa's Oracle with Demonic Consultation) are not covered: the check is for permanents only.

**Fixtures** (`ThreatWeightingFixturesTest`; P0 holds Beast Within unless said otherwise):

| board | result |
|---|---|
| P1: Ghave (1 counter) + Ashnod's Altar + Primal Vigor + Craterhoof Behemoth, the loop known as a win | Primal Vigor destroyed |
| the same loop known as what Spellbook says it is, a resource loop | Craterhoof Behemoth destroyed |
| P1: Exquisite Blood + Sanguine Bond (win); P2: Ghave + Ashnod's Altar + Primal Vigor (resource) | Exquisite Blood destroyed |
| overlapping definitions: the same combo twice, a four card superset, a mana combo and a resource pair sharing pieces | every piece +1000, exactly: not added up |
| P1: Warren Soultrader + Blood Artist out, casts Gravecrawler (1 mana, the last card of a Spellbook win); P0 holds Counterspell; 8 seeds | P1 cast it 8 times; the stock AI countered 5, with combo weights 8 |
| change 2's three boards (`ComboTargetingFixturesTest`) | unchanged |

**22-game suite, combo targeting on** (`runs/full-combo2`, against change 2's run): 22 of 22 games identical. In this field no spell completed a catalogued combo while someone held a counterspell.

**22-game suite, combo targeting + deck knowledge** (`runs/full-combo-deck3`, against change 5's `runs/full-combo-deck2`): 21 of 22 identical. In game 7 the Ghave deck had Ghave + Ashnod's Altar + Primal Vigor out (Spellbook: unbounded tokens and counters, a resource loop, now +50) next to Phyrexian Altar (one card short of the catalogue's Ghave + Phyrexian Altar + Doubling Season win, +300). Krosan Grip went to Phyrexian Altar instead of Primal Vigor, and a different seat won, on turn 25 instead of 34. That is one game: the weights are judged by the fixtures, not by this outcome. The 21 unchanged games took 4% less time (noise), so there is no measurable cost.

## Change 7: an engine-heavy benchmark, the remaining fixtures, the combined budget and the defaults

**An engine-heavy population** (`bench/speed-suite-engines.json`, decks in `bench/engine-population/config.json`). In the tournament field only the Ghave deck has engines, so a cost or a gain elsewhere would go unseen. `scripts/engine-population.py` ranks Forge's 184 Commander precons by engine content. It counts cards by category from their Oracle text, and the Commander Spellbook combos each deck can assemble, offline. Fifteen precons were picked to cover every category, plus the Ghave list:

| category | decks |
|---|---|
| tokens, doublers | Mardu Surge, Squirreled Away, Goblin Storm, Tinker Time (artifact tokens), Creative Energy |
| aristocrats, sacrifice outlets, noncombat drain | Blight Curse, Power Hungry, Witherbloom Pestilence, Squirreled Away, Goblin Storm |
| sacrifice for mana | ghave-saprolings, Goblin Storm |
| untap engines | Eternal Bargain, Jump Scare! |
| +1/+1 counters, proliferate | Breed Lethality, Counter Blitz |
| recursion | Desert Bloom, World Shaper, Eternal Bargain |
| infinite mana or tokens (Spellbook) | Creative Energy (2 mana, 7 resource combos), Living Energy (3 mana), Jump Scare! (2 mana), Eternal Bargain (2 win), ghave-saprolings (4 win, 6 mana, 11 resource) |
| disruption | World Shaper, Squirreled Away, Blight Curse, Counter Blitz |

32 games: eight rounds of four pods, each deck in 8 games against varied opponents (seats drawn with a fixed seed). One seed (pod 20, seed 5019) ran for over four minutes on its own with everything off, so it was replaced (seed 5032; the same seats took 25–32 s with four other seeds). The suite takes about 130 s.

| engine suite (32 games) | everything off | engines + combo targeting + deck knowledge |
|---|---|---|
| games identical | 32 of 32 on a rerun (same build) | 28 of 32 against off |
| unchanged games, summed | 497.7 s; rerun 496.4 s (−0.3%), 514.5 s (+3.4%) | −3.9% and +3.1% in two pairings: noise |
| resource engines | | 9,902 gate calls (0.2 s), 71 measurements, 101 game copies; 5.2 s measuring in 484 s of games (1.1%) |
| median / P95 / worst game | 12.7 / 29.9–30.9 / 35.7–37.9 s | 12.4–14.3 / 29.2–30.9 / 33.3–39.7 s |
| choose-spell decision P95 / P99 / max | 13.4 / 29.4 / 840 ms | 13.9 / 32.3 / 834 ms |
| live heap (largest after a full GC) | 543 MB | 537 MB |
| heap after any GC, largest | 2,497 MB; rerun 2,718 MB | 2,913 MB; 2,721 MB; 2,887 MB |
| outcomes | | 31 of 32 same winner; deck points p = 1.00 |

- **Heap after any collection** moves by 9% between runs of the same build: it depends on when collections happen. The live data after full collections is the steadier measure, and it did not grow.
- **The changed games:** World Shaper's Omnath trigger aimed at a different creature (combo targeting), and the Ghave deck ran its engine twice. Jump Scare! activated Giggling Skitterspike instead of casting Zimone; that change was not traced to a logged play.
- **Memory fix found here:** the first all-on run held every Spellbook combo in memory for the whole run (118,936 records; heap after any GC +17% in that run). Now the snapshot is read only when a deck's list isn't kept on disk yet. A run computes its decks' lists up front and then lets the combos go, and card names are shared between combos. The record's knowledge source no longer gives a combo count: it depended on the load.

**Remaining fixtures** (`EngineFixturesTest`; all 15 pass):

| item | board | result |
|---|---|---|
| a replacement effect that changes the loop | Ghave + Ashnod's Altar + Doubling Season + Zulaport Cutthroat (drains when a creature dies) | wins in the turn |
| | the same with an opponent's Rest in Peace (the tokens are exiled, nothing dies) | measured as no drain (`oppLoss=0`), bounded rounds only, nobody loses |
| | the same with Disenchant in hand | Rest in Peace destroyed, the battlefield changed, abilities measured again, the drain wins in the turn |
| a combo that can't be used for now | the Bats loop with an opponent's Linvala, Keeper of Silence ("activated abilities of creatures your opponents control can't be activated") | nothing activated, nothing lost |
| | the same with Swords to Plowshares in hand | Linvala exiled, the loop wins the same turn |
| an ability that becomes available during the turn | Ghave + Altar + Bats, Doubling Season in hand, six lands | the normal AI casts Season, the loop now exists, it wins in that turn. The stock AI casts Season and stops |
| infinite mana with and without an outlet | Ghave + Altar + Season with Exsanguinate in hand / with nothing to spend it on | runs until the spell is lethal / bounded rounds (existing fixtures) |
| tokens with and without an outlet | the same loop with Mirkwood Bats / without | wins the turn it is assembled / bounded rounds (existing fixtures) |

- **Bug found by the Linvala board:** the engine checked `canPlay()`, which in Forge doesn't apply "can't be activated" statics; the AI checks them separately (`checkRestrictions`). The engine activated Ghave through Linvala's lock. Fixed: every step, and the mana counted as available, now passes `checkRestrictions` too. The engine suite played identically after the fix (32 of 32), so no suite game had hit it.

**Combined budget, 22-game suite** (engines + combo targeting + deck knowledge; 4 threads, `-Xmx6g`, ParallelGC). The machine was 11–13% faster than on the day of the reference: the current build with the three off played all 22 games exactly as the reference in 483.8 s and 477.1 s, against 546.3 s. So the cost is measured against a same-day run with the settings off:

| metric | same day, settings off | all three on | change | target / ceiling |
|---|---|---|---|---|
| ordinary games, summed (10, all unchanged) | 96.0 s | 96.6 s | +0.7% | +3% / +5% |
| expensive games, summed: the 6 unchanged | 151.2 s | 149.7 s | −1.0% | +5% / +15% |
| expensive games, all 8 | 201.3 s | 178.1 s | −11.5% (two games ended sooner) | |
| pathological games (4, all unchanged) | 186.5 s | 184.4 s | −1.1% | |
| P95 game | 50.1 s | 48.2 s | −4% | +10% / +20% |
| worst game (unchanged game) | 51.4 s | 54.3 s | +5.6% | |
| heap after collection: median / P95 / max | 1,321 / 2,097 / 2,229 MB | 1,183 / 2,207 / 2,387 MB | −10% / +5.2% / +7.1% | +5% / +15% |
| live heap (largest after a full GC) | 1,273 MB | 1,227 MB | −3.6% | |
| network requests during simulation | 0 | 0 | | 0 |
| games changed | | 2 of 22, both the Ghave deck's: in game 56/0 it ran its engine (same winner, two turns sooner); in game 6/0 it activated Slimefoot, the Stowaway, rather than lose it, and won on turn 43 (Enhanced Evolution won on turn 59 before) | | |

- **Tournament wall time** was not rerun: the 200-game suite takes over five minutes. The 22 games and the 32 engine games bound it, since every cost above is within noise.
- **Worst case:** the worst game is a pathological game that played the same with the settings on; its +5.6% is inside the pathological group's −1.1%.

**Default decisions** (the acceptance rule: competency shown by fixtures, tests passing, reproducible, within budget; a significant win-rate change is not required):

| setting | decision | why |
|---|---|---|
| `aiEngines` | **on** | engine fixtures (15), budget met, reproducible (identical reruns) |
| `aiComboTargeting` (patches 0030, 0033) | **on** | targeting and counter fixtures (7), budget met, reproducible |
| `aiDeckKnowledge` (patch 0032) | **on** | the same knowledge for every seat, from the open decklists; the run records the source (`informationAccess`). Without the local Spellbook snapshot (not committed; see change 5) it uses Forge's catalogue only, and the record says so |
| `aiSurePlays`, `aiComboAssembly` (patch 0031) | off | unchanged decision: in this field they mostly change timing heuristics nobody has measured as better |

- Each switch turns off with `-Dbench.engines=false`, `-Dbench.comboTargeting=false` or `-Dbench.deckKnowledge=false`. With all three off, the 22-game suite plays exactly as the reference (22 of 22).
- With the new defaults, the 22-game suite plays exactly as the all-on run (22 of 22).
- **Comparisons with older runs:** results made before this change, and their configs (which don't name these settings), were made with the three off. To replay them, pass the three `=false` switches. Results made before changes 8–18 were made with those eleven off too: replaying one of them also needs `-Dbench.multiplayerWipes=false -Dbench.tokenFodder=false -Dbench.optionalSubs=false -Dbench.lifeX=false -Dbench.harmlessEtb=false -Dbench.repeatModes=false -Dbench.madnessPlays=false -Dbench.freeTriggers=false -Dbench.sharedDraw=false -Dbench.upToTargets=false -Dbench.attachCreated=false`.

## Audit 2: which cards the AI leaves unused, and why (`CardProbeTest`)

The card-usage audit (`scripts/card-usage.py`) reads real games, so a card that is never drawn looks the same as one the AI refuses. `CardProbeTest` (opt-in: `-Dbench.probe=CONFIG`) removes that doubt. Each nonland card of a config's decks goes in P0's hand on a rich board:

- fifteen lands of every colour, creatures and tokens to sacrifice, cards in graveyard and library;
- opponents with creatures, an artifact and an enchantment to target.

If the card is a permanent with an activated ability, it also goes on the battlefield. The AI plays P0's turn, or a full round. At each of P0's main-phase priorities the probe records the AI's verdict on every legal, affordable spell or ability. Where `canPlaySa` folds a refusal into `CantPlayAi`, it records the API logic's own reason (`TargetingFailed`, `MissingPhaseRestrictions`, `CostNotAcceptable`, ...).

On the 818 nonland cards of the engine population (`bench/engine-population/config.json`):

| | one turn | a full round, for the cards still unused |
|---|---|---|
| not cast from hand | 100 (91 with a legal, affordable choice declined) | 90 (83) |
| abilities never activated | 155 (100) | 131 (76) |

A full round clears the instant-speed cards, which Forge keeps for an opponent's end step. What is left, by the API's reason, is mostly right on this board:

- counterspells with nothing to counter;
- -2/-2 effects against 4/4s;
- sacrifice outlets with no payoff;
- recursion with nothing worth returning.

The leads that hold up:

- **Board wipes, by kind.** Blasphemous Act, Chain Reaction, Famine and Vampires' Vengeance (DamageAll); Languish (PumpAll); Black Sun's Zenith (PutCounterAll); Toxic Deluge (PumpAll with an X life cost, flagged `AI:RemoveDeck:All`). All of them were declined on a board where two opponents hold the big creatures. Two of the precons never cast Toxic Deluge in eight games each. The cause is the same in four AI classes: each weighs the wipe against one opponent picked without looking at the board. Fixed in change 8, Toxic Deluge included.
- **Creatures with a mandatory drawback trigger on entering** (`BadEtbEffects`: Channeler Initiate, Druid of Purification, Puppeteer Clique, ...): never cast, even when the drawback has a harmless target such as the creature itself.
- **X life costs** (Fire Covenant `CantAfford`, Toxic Deluge): the AI doesn't choose an X paid in life.
- **Sacrifice costs** (`CostNotAcceptable`: Carnage Altar, Yavimaya Elder, Stronghold Assassin, Deadly Dispute with tokens to spare): declined even when a token is there to pay. Fixed in change 9 for costs that sacrifice another permanent; Yavimaya Elder, which sacrifices itself, is a separate rule.

## Change 8: board wipes judged against every opponent (patch 0034, setting `aiMultiplayerWipes`)

Forge's AI for an effect that kills creatures on every side weighs what one opponent loses against what the AI loses. That opponent is picked without looking at the board:

| wipe | Forge AI class | the opponent it looks at |
|---|---|---|
| damage to each creature (Blasphemous Act, Chain Reaction) | `DamageAllAi` | lowest life |
| -X/-X to each creature (Languish) | `PumpAllAi` | highest life |
| -1/-1 counters on each creature (Black Sun's Zenith) | `CountersPutAllAi` | lowest life; counts that player's kills only, ignores its own losses, and always spends all its mana on X |
| destroy (Wrath of God, Austere Command, Massacre) | `DestroyAllAi` | the first in turn order; the threshold is shared among the opponents (200 / opponents) |

A wipe that would clear the board of the player to fear is judged on a player who may have nothing to lose, and held.

**The change.** With more than one opponent, every opponent's losses count (`forge.ai.MassRemoval`, in Forge's own creature-evaluation units). The wipe is cast when both of these hold:

1. **The hardest-hit opponent loses more than the AI**, by Forge's multiplayer threshold (200 / opponents). The AI doesn't trade into the table when it is the one ahead.
2. **All opponents together lose more than the AI**, by Forge's original 200. A wipe isn't spent as removal for one small creature.

-1/-1 counters stay, so a creature that survives them is costed by what it keeps losing (15 a point of power, 10 of toughness, the evaluator's own weights). The smallest X that gets the most out of the wipe is chosen, as Forge already does for damage wipes. **Toxic Deluge** (-X/-X to every creature, X paid in life) is scripted without `IsCurse`, so Forge reads it as a pump with X unset. Its X choice would take the most life the cost allows. With the switch, a -X/-X to every creature with a free X is a wipe like the others:

- X is the smallest that gets the most out of it, under the same two conditions;
- X paid in life is capped at half the AI's life, never leaving less than the 4 life Forge's cost check keeps.

One-shot effects only: a repeatable source (Pestilence) and anything that targets keep Forge's logic. With one opponent nothing changes.

**Fixtures** (`BoardWipeTest`). P0 has a Grizzly Bears, a Llanowar Elves, the wipe and the mana. The opponents:

- P1: lowest life and an Elf.
- P2: Serra Angel, Hill Giant and Craw Wurm.
- P3: highest life and a Bear.

| | stock | `aiMultiplayerWipes` |
|---|---|---|
| Blasphemous Act, Languish, Black Sun's Zenith, Wrath of God against that board | held, all four | cast, all four; P2's board gone |
| Toxic Deluge against that board | held | cast |
| the same with P0 holding the three big creatures and P2 a Bear | | held, all four. The first version cast Black Sun's Zenith for X=1 to kill the Elf: condition 2 and the counter cost are what stop that |
| Toxic Deluge on that last board | | cast for X=2, 2 life: the three opponents' small creatures die, none of the AI's |

**Speed.** With the switch off, the 22-game suite plays exactly as the previous default (22 of 22). With it on, 13 of 22 games change, and wipe casts go from 17 to 21. Some first differences are not wipes: when a wipe's verdict changes, the order of later random draws in the game changes too. Two cast wipes, checked in the logs:

- Black Sun's Zenith for X=3, exactly enough for an opponent's two 3-toughness dragons.
- Austere Command, cast free from Chaos Wand.

Cost, measured on the 9 games that play the same either way. Six runs alternated on, off, off, on, on, off; for each game, the median of the three runs:

| class | off | on | change |
|---|---|---|---|
| ordinary (3) | 35.4 s | 34.4 s | −3.0% |
| expensive (5) | 145.0 s | 151.2 s | +4.3% |
| pathological (1) | 51.7 s | 54.1 s | +4.7% |
| all (9) | 232.1 s | 239.7 s | +3.3% |

Each of the three on/off pairs came out between +1.7% and +4.6%. Two runs with the switch off differed by 10% on the full suite the same afternoon, so read these as an upper bound near the noise. The cost is the evaluation of every player's creatures each time a wipe in hand is considered. Collecting each player's creatures once per evaluation, and capping X at the toughest creature's toughness, is already in. No data is kept between decisions, so memory is unchanged.

**Engine population** (`bench/speed-suite-engines.json`; two of its decks play Toxic Deluge, none in the tournament field does), with the switch off and then on:

| | off | on |
|---|---|---|
| games changed | | 16 of 32 |
| wipe casts | 12 | 20 |
| Toxic Deluge | 0 | 4 |

In the logs, the four Toxic Deluges clear:

- Avenger of Zendikar and its Plants;
- five Thopter tokens and three Spirit tokens;
- Omnath, Locus of Rage;
- a Dina with an Endless Cockroaches.

The 16 unchanged games: +2.9% (noise level).

**Default: on.** It meets the acceptance rule: fixtures both ways, tests pass (59 run, 0 failures, 3 opt-in skipped), reproducible, and within budget (tournament +5%, expensive +5%). Whether the decks win more often with it is an acceptance question, deferred. `-Dbench.multiplayerWipes=false` turns it off.

## Change 9: tokens as sacrifice fodder (patch 0035, setting `aiTokenFodder`)

Forge's AI pays "sacrifice a creature" (or an artifact, ...) only with a permanent that one of these marks as expendable:

- the paying card's script names one (`AIPreference:SacCost`);
- the permanent's own script marks it as fodder (`SacMe`).

Otherwise it gives up lands it no longer needs, or anything when about to die. Its generic rule, `SACRIFICE_DEFAULT_PREF_ENABLE`, is off in every profile but Experimental. That rule takes tokens and also nontoken cards of mana value 0–2, such as Sol Ring and the Signets. So every card whose script names no preference is never used:

- spells with a sacrifice as an additional cost: Deadly Dispute;
- outlets: Carnage Altar, Stronghold Assassin, Herald of Anguish.

It doesn't matter how many tokens are on the board.

**The change.** When no card-specific preference applies, a token is fodder: the part of Forge's default rule that gives up nothing the deck paid a card for.

- A creature token counts when the creature evaluation puts it at the profile's own limit (`SACRIFICE_DEFAULT_PREF_MAX_CREATURE_EVAL`, 135: a 2/2 token, not a 3/3) or below.
- A noncreature token counts at mana value 0: Treasure, Clue, Food, Powerstone, but not a token copy of a mana rock.
- The cheapest is chosen by the same measure as sacrifices for mana (`ManaSacrifice.chooseFodder`).

Mana abilities keep their own trade-off (change from M1). Whether the effect is worth playing is still each API's logic.

**Fixtures** (`TokenFodderTest`). P0 has nine lands, two Saproling tokens and a Grizzly Bears; P1 has a Serra Angel.

| board | stock | `aiTokenFodder` |
|---|---|---|
| Deadly Dispute in hand | not cast | cast; a Saproling paid, the Bears stays |
| Stronghold Assassin in play | not activated | Serra Angel destroyed for a Saproling |
| the same two with no tokens | | not used; the Bears is never fodder |
| Carnage Altar, Goblin Bombardment | | the Altar draws two cards for the two Saprolings. Bombardment is not used at 40 life (the damage logic's call); the Bears is never fodder |

**Speed suite.** With the switch off, 22 of 22 games play exactly as the previous default. With it on, 3 of 22 games change, all with the same winner:

- Herald of Anguish sacrifices a Powerstone token, and in another game a 2/1 Myr token, each time to kill a creature;
- Ghave's High Market sacrifices a Saproling for a life point and a Slimefoot drain.

The 19 unchanged games took 4.5% less time, which is noise. The check is one filter over the candidates when a sacrifice cost is considered, and keeps no data.

**Default: on.** Fixtures both ways, tests pass (58 run, 0 failures, 3 opt-in skipped), reproducible, no measurable cost. `-Dbench.tokenFodder=false` turns it off.

## Change 10: optional sub-effects don't veto (patch 0036, setting `aiOptionalSubs`)

Forge's AI approves a spell's main effect, then asks each sub-effect whether it is worth it (`chkDrawbackWithSubs`), and a single "no" stops the whole spell. Tezzeret's Gambit (draw two cards, then proliferate) is never cast while nothing has a counter: the proliferate logic says no. The same goes for Vraska, Betrayal's Sting's draw-and-proliferate ability.

**The change.** A sub-effect its controller may decline when it resolves can't make the spell worse, so its "no" no longer vetoes. That covers:

- proliferate, where any number of permanents and players may be chosen, none included;
- an effect its script makes optional for the controller (`Optional$ True`, with no other player deciding and nothing targeted).

Every other sub-effect still vetoes as before. This is deliberately narrow: "up to one target" and other partial choices are left alone, because the rest of such an effect still happens.

**Fixture** (`OptionalSubEffectTest`): Tezzeret's Gambit with nothing to proliferate. Stock: not cast. With the setting: cast.

**Card probe.** On the 221 cards the probe still found unused before changes 8–10, 18 are now used. One of them is from this change (Tezzeret's Gambit); the rest are from changes 8 and 9.

**Speed suite.** With the switch off, 22 of 22 games play exactly as the previous default. With it on, 7 of 22 change, 17 with the same winner. The first differences:

- Tezzeret's Gambit cast, in three games;
- Vraska, Betrayal's Sting's draw-and-proliferate ability, in two;
- Merciful Mandate;
- a life payment for Tezzeret's Gambit's Phyrexian mana.

The 15 unchanged games took 4.6% longer. The new code runs only after a sub-effect has already said no, so this is noise: the same afternoon, a run whose new code no game reached measured +6.5%.

**Default: on.** Fixture both ways, tests pass (60 run, 0 failures, 3 opt-in skipped), reproducible. `-Dbench.optionalSubs=false` turns it off.

## Change 11: X paid in life (patch 0037, setting `aiLifeX`)

For a spell with X in its cost, Forge's AI takes the most X it can pay (`setMaxXValue`). When X is paid in life, that is the AI's whole life total. The damage logic then checks the life cost (`checkLifeCost`, which keeps 4 life) and refuses: Fire Covenant (pay X life, X damage divided among any number of creatures) is never cast, whatever the board. The card probe gave it `CantAfford` at every priority.

**The change.**

- An X paid in life is capped at what the AI can pay and still keep the life it keeps for life costs (the script's `AILifeThreshold`, else 4), and at half its life.
- A divided X (damage divided as you choose) is then set to the damage its chosen targets were given. Each target gets what kills it, so X is the sum of what the targets need, not the most that could be paid. Before, X stayed at the maximum while the shares added up to less.

This is in `setMaxXValue`, so it applies to every X paid in life whose API logic uses it. Toxic Deluge already chose its own X (change 8).

**Fixture** (`LifeXTest`): Fire Covenant against a Serra Angel (4/4) and a Grizzly Bears (2/2).

- At 40 life: stock, not cast. With the setting, both die for 6 life.
- At 7 life: X is capped at 3, so only the Bears dies, for 2 life. The Angel stays.

**Card probe.** The four still-unused cards refused with `CantAfford` were probed again. Fire Covenant is now cast. The other three are right to wait on that board:

- Siege-Gang Commander and Siege-Gang Lieutenant: the only Goblin to sacrifice is the card itself.
- Vile Requiem: it has no verse counters yet.

**Speed suite.** With the switch off, 22 of 22 games play exactly as the previous default. With it on, 3 of 22 change, each first at a Fire Covenant: 15 life against five creatures, 5 against one, and 1 against an Inkling token. One winner changed.

The 19 unchanged games took 6.6% longer in that pair of runs. Four alternated runs (off, on, on, off) of the 9 timing games, all identical both ways, gave −5.8% (ordinary −6.0%, expensive −5.5%, pathological −6.8%). So there is no measurable cost: the new code is one loop over the cost parts when X is chosen.

**Default: on.** Fixture both ways, tests pass (62 run, 0 failures, 3 opt-in skipped), reproducible. `-Dbench.lifeX=false` turns it off.

## Change 12: creatures whose enters trigger can't hurt (patch 0038, setting `aiHarmlessEtb`)

Before casting a creature, Forge's AI asks its logic about each mandatory enters trigger as if the trigger were optional (`checkETBEffects`). If the answer is no, it holds the creature (`BadEtbEffects`) unless its life is in danger. That makes sense for a trigger that hurts the AI, such as Channeler Initiate's three -1/-1 counters on its own creature. It doesn't for a trigger that can't cost anything:

- **Zero targets allowed.** Deepglow Skate doubles the counters on any number of permanents. Depthshaker Titan aims at any number of artifacts. Diluvian Primordial casts up to one card from each opponent's graveyard. Hazel's Brewmaster exiles up to one card from a graveyard, then makes a Food.
- **A helpful effect with only the AI's own things to aim at.** Gatta and Luzzu protects a creature you control.

The card probe found 11 creatures held for `BadEtbEffects`.

**The change.** A trigger the AI's logic says no to no longer holds the creature back when all of these hold:

- the trigger is not a curse;
- the rest of its chain is approved;
- its first effect allows zero targets, or it is a helpful kind (pump, +1/+1 and other counters except -1/-1, an effect, protection, animate, untap, regenerate) and every legal target is the AI's own (the creature itself counts).

Everything else is held as before: curses, effects that need an opponent's permanent, effects with no target at all. Holding a recursion creature until its graveyard has a target is left alone, as a judgment call. The question about the rest of the chain is asked on a random-number stream of its own: Forge's logic sometimes plays "80% of the time", and asking must not move the game's own sequence.

**Fixture** (`HarmlessEtbTest`):

- Deepglow Skate, Hazel's Brewmaster and Gatta and Luzzu: stock, held; with the setting, cast. The AI's Bears and the opponent's Hill Giant are untouched.
- Deepglow Skate with +1/+1 counters on both sides: the opponent's counters are not doubled.
- Channeler Initiate, whose trigger is a curse: still held.

**Speed suite.** With the switch off, 22 of 22 games play exactly as the previous default. With it on, 8 of 22 change:

- **Direct:** in three, the first differing cast is the creature itself (Deepglow Skate, Depthshaker Titan, Diluvian Primordial).
- **Knock-on:** in the others, the first difference is an earlier decision made with the creature now counted as playable. Examples: which of two Plains is played, or the order the AI tries its spells.

The 14 unchanged games took 0.7% longer (−4.7% and −2.9% in two earlier builds of the same change).

**Default: on.** Fixture both ways, tests pass (65 run, 0 failures, 3 opt-in skipped), reproducible. `-Dbench.harmlessEtb=false` turns it off.

## Change 13: modes chosen more than once (patch 0039, setting `aiRepeatModes`)

The confluences ("choose three; you may choose the same mode more than once") and similar cards are modal spells that may repeat a mode. Forge supports repeated modes when a person casts them, but its AI never repeats one (`CharmAi`: "the AI doesn't know how to effectively handle repeated choices"). It approves each mode on its own and casts the spell only if three different modes pass. Fiery Confluence is held unless there is an artifact to destroy and the 1-damage sweep is also worth it, so the card probe gave it `CantPlayAi` at every priority.

**The change.** When such a spell is short of approved modes, the missing choices are filled by repeating one it approved, if that mode's worth adds up with each copy:

- untargeted, and only helping the AI (a token, a card while the library has enough, a basic land from the library, proliferate, scry, life), or only hurting its opponents (damage or life loss to each opponent);
- a mode that hits every creature or needs a target is not repeated: the second copy is worth something else;
- among those, tokens come first, then cards, damage to opponents, land, proliferate or scry, and life last.

**Fixture** (`RepeatModesTest`):

- Fiery Confluence, with a Sol Ring on an opponent's side. Stock: held. With the setting: the Sol Ring is destroyed and each opponent is dealt 2 damage twice. The 1-damage mode is not chosen, so the AI's Grizzly Bears lives.
- Righteous Confluence, with no enchantment to exile. Stock: held. With the setting: two Knight tokens and 5 life.

**Speed suites.**

- 22-game suite: no deck plays such a card. With the switch on, 22 of 22 games are identical to it off.
- Engine suite: 2 of 32 games change. In one, Fiery Confluence is cast (2 damage twice to each opponent and an artifact destroyed), and the winner changes. In the other, no cast differs: the AI now reaches its usual "80% of the time" roll for the Confluence it holds, which moves the game's random sequence.
- Timing: the unchanged games read +8.4% and +10.8% in off-then-on pairs. Four alternated runs (off, on, on, off) of the 9 timing games, all identical both ways, gave −5.0%. Their totals (210, 210, 204, 226 s) show the drift between runs. The new code runs only for a spell that may repeat modes and is short of approved ones.

**Default: on.** Fixture both ways, tests pass (67 run, 0 failures, 3 opt-in skipped), reproducible. `-Dbench.repeatModes=false` turns it off.

## Change 14: madness without Monte Carlo (patch 0040, setting `aiMadnessPlays`)

Found with the competency workloads (`bench/competency-workloads`). Forge's deck plan recognises a madness deck (`ComboPlan`: at least three madness cards and three discard outlets) and has the right plays for it, but the one that makes the outlet play (`sureMadnessPlay`) runs only in Monte Carlo's picker. Without it, the plan only holds the outlet back until the madness window, which is set for the rollouts: the AI's second main phase for a sorcery-speed outlet, the opponent's end step for an instant-speed one. Anje Falkenrath ({T}, discard a card: draw a card) waited for an end step it often reached tapped. Meanwhile the plain heuristics hard-cast the madness cards: Alchemist's Greeting for five mana instead of two.

**The change.** Without Monte Carlo, in a deck the plan reads as a madness deck:

- the outlet play that turns a castable madness card into a cheap spell is made at once, before the other plays are chosen;
- on the AI's own turn the madness window is any main phase, whatever the outlet's speed;
- the discard is the most valuable madness card whose madness cost can be paid (the plan's own choice, unchanged), and the madness card must have a legal target.

On an opponent's turn the window is unchanged (their end step, for an instant-speed outlet). Games with Monte Carlo on are unchanged.

**A fixture fix found on the way.** The AI reads its deck plan once, at its first decision. In a fixture that can come before the state is applied, so the plan was read from the entrant's deck the fixture starts with, not from the state's cards. Fixtures now have the AI read it again once the state is in place. All existing tests pass with it.

**Fixture** (`MadnessPlaysTest`): Merciless Rage's list as P0's library, Anje Falkenrath and six lands, Fiery Temper, Alchemist's Greeting and Bloodhall Priest in hand; two turns.
- Stock: Alchemist's Greeting is hard-cast. Only Fiery Temper is cast for its madness cost, at an opponent's end step.
- With the setting: Anje discards all three, and all three are cast for their madness costs. Bloodhall Priest, a 4/4, is on the battlefield.

**Speed suite.** With only this switch on, 22 of 22 games are identical to the previous default; no deck of the suite is a madness deck. Timing: +1.4% (noise).

**Default: on.** Fixture both ways, tests pass (72 run, 0 failures, 3 opt-in skipped), reproducible. `-Dbench.madnessPlays=false` turns it off.

## Change 15: free triggers that only help (patch 0041, setting `aiFreeTriggers`)

The re-probe after change 12 still found 23 permanents held for `BadEtbEffects` on the workloads. Four were creatures whose trigger has nothing to do now, but can't hurt:

- **Radiant Solar** (venture). Forge's venture logic waits for the opponent's end step when an ability has a mana cost. A trigger's cost is `{0}`, which Forge counts as a mana cost, so the free venture was refused at any other moment.
- **Threefold Thunderhulk.** It makes Gnome tokens equal to its power, which the logic reads as 0 before it enters.
- **Tower Winder** searches for a Command Tower that is not in the library.
- **Cyberdrive Awakener** animates noncreature artifacts the AI does not have.

**The change.**
- A free venture is taken whatever the phase.
- A creature is no longer held for an untargeted enters trigger that only does something for the AI, if the rest of the trigger's chain is approved (asked on a random-number stream of its own, as in change 12). Such a trigger:
  - makes the AI's tokens;
  - ventures, or takes the initiative;
  - gains it life;
  - scries, surveils, investigates, amasses, explores or discovers;
  - searches its own library or graveyard for its hand or battlefield;
  - pumps, animates or puts counters (not −1/−1) only on what it controls.
- Effects given to another player, and targeted effects, are judged as before.

**Fixture** (`FreeTriggersTest`): each of the four with nine lands. Stock: held. With the setting: cast.

**Re-probe** of the 23 held permanents: the four are now cast. The others are right to wait, or are left for later:
- **Right to wait:**
  - a targeted trigger with nothing worth hitting (Phantom Steed, Savvy Trader, Soul-Guide Lantern, Titania);
  - a flash answer (Smirking Spelljacker);
  - a kicker-only effect (Thieving Skydiver);
  - a symmetric poison counter (Ichor Rats).
- **Left for later:**
  - Sphinx of Enlightenment, refused because an opponent draws one card while the AI draws two;
  - Wreck Hunter, whose token trigger targets a player to count artifacts.

These two are in the competency matrix.

**Speed suite.** With both switches on, 3 of 22 games change. Each first differs at a decision the log does not show (which Forge is fetched, which Island is played, which creatures attack). That is the knock-on seen in change 12: a creature that was held is now evaluated further, which moves the game's random sequence. With this switch off, 22 of 22 are identical. The 19 unchanged games took 2.1% less time (noise).

**Default: on.** Fixture both ways, tests pass (72 run, 0 failures, 3 opt-in skipped), reproducible. `-Dbench.freeTriggers=false` turns it off.

## Change 16: card draw shared with an opponent (patch 0042, setting `aiSharedDraw`)

Forge's draw logic never makes an opponent draw, unless the draw would deck them. So "you and target opponent each draw" was never used, and a creature whose enters trigger gives an opponent a card was held (`BadEtbEffects`). The custom-deck probe found this on Loran of the Third Path (tap: you and target opponent each draw a card) and Sphinx of Enlightenment (target opponent draws one, you draw two). Commander William Riker has the same ability.

**The change.** The AI gives the cards to its weakest opponent (lowest life, then fewest cards in hand) when:
- it draws more than that opponent; or
- it draws as many, and has two or more opponents (an even trade with one opponent of three is still a gain against the other two).

It also needs:
- a library that leaves the AI at least three cards after the draw;
- nothing in the chain except draws.

Curses and effects that pay X are judged as before.

**Fixture** (`SharedDrawTest`):
- Loran of the Third Path on the battlefield, four turns. Stock: never activated. With the setting: activated once, and the opponents draw one card more.
- Sphinx of Enlightenment in hand, nine lands. Stock: held. With the setting: cast, and one opponent draws a card.

**Probe** (`research/results/probe/shared-draw-{off,on}.tsv`, four turns, one thread): Loran and Commander William Riker are activated with the setting and never without it. Sphinx is cast. Communal Brewing is change 17's case.

**Speed suite.** With this switch and the first part of change 17 on, 22 of 22 games were identical (no deck in the suite plays such a card), at +1.0% against the same day with both off (noise).

**Default: on.** `-Dbench.sharedDraw=false` turns it off.

## Change 17: "up to N" targets with none worth choosing (patch 0043, setting `aiUpToTargets`)

An effect aimed at "up to one target" or "any number of targets" may legally have none. Forge's AI treated the lack of a target it liked as a refusal in three places.

**Where the refusal happened, and what changed:**
- **A sub-effect vetoed the whole spell or ability.**
  - Example: Seven of Nine, Tertiary Adjunct loots for {T}. Discarding a nonland card adds a reflexive trigger: two charge counters on up to one target artifact. With no artifact worth charging, that trigger failed targeting, and the AI never looted.
  - Scale: 137 cards with a spell or activated ability have such a sub-effect.
  - Now: a sub-effect that allows zero targets and fails only on targeting takes none, and the rest of the chain is judged as usual. This covers reflexive triggers too, because their ability is judged through the same check.
- **An enters trigger held a noncreature permanent.** Change 12 already covered creatures.
  - Example: Communal Brewing ("any number of target opponents each draw a card").
  - Now: such a permanent is cast when its trigger allows zero targets, is not a curse, and the rest of the chain is approved. It must also do something besides the trigger: a static ability, a non-mana activated ability, or another trigger that is not its own leaving the battlefield. A removal enchantment that exiles "up to one" target until it leaves has nothing else, and is still held.
- **A mandatory trigger forced a target its logic did not want** (fights only).
  - Example: once the change above cast Warbriar Blessing, its fight trigger took any legal target. The enchanted creature fought the opponent's Serra Angel and died.
  - Now: a fight with up to one target is first asked as if optional. When the AI's logic wants no fight, the AI chooses none.
  - Why only fights: elsewhere the forced targets the suite showed cost nothing (Deepglow Skate doubling counters on a land without counters, Timin tapping an opponent's creature). Asking twice can also change a game unrelated to the card: the logic may copy cards and use up ids and timestamps. With the check on every up-to trigger, 12 of 22 suite games changed.
  - An effect the AI may still decline when it resolves (Diluvian Primordial: "you may cast up to one target ...") is never narrowed. A first version did narrow it, and lost Diluvian's free spells.

**Fixture** (`UpToTargetsTest`):
- Seven of Nine with a nonland card in hand and no artifact. Stock: no loot. With the setting: draws one, discards one.
- Communal Brewing, Chainsaw and Warbriar Blessing on the probe's rich board. Stock: held. With the setting: cast, and still on the battlefield at the end of the turn (Warbriar's creature does not fight).

**Probe** (`research/results/probe/upto-targets-{off,on}.tsv`): the 184 cards with an up-to sub-effect or an up-to enters trigger on a noncreature permanent, on the rich board with one thread.
- Cast: 84 → 107. Seven of Nine's loot is now activated.
- None lost.
- The 23 newly cast:
  - Back for More, Trick Shot and Conduct Electricity: their second target is optional;
  - Dark Salvation, Mega Flare, Pyretic Rebirth and Crawl from the Cellar;
  - the fight auras Pitiless Fists, Meltstrider's Resolve and Warbriar Blessing;
  - Chainsaw, Sky Cycle, a Case, U.S.S. Defiant and others.

<a id="probe-threads"></a>**Probe threads.** Run with four threads (the default), the probe gave different verdicts from one run to the next on a few cards (Abomination, Terrifying Titan; Badlands Revival; Closing Statement; Primal Might). With one thread it was repeatable. The cause was Forge's shared token database, fixed by patch 0045:

- Games played at once were set up identically, but in a fresh program some reached their first priority having drawn 4 more random numbers (399 instead of 395 in the Closing Statement game). Everything after that differed.
- MyRandom's draw tally (`-Dforge.undo.debug=true`) pointed at `TokenDb`. Its token lookups pick a printing with `Aggregates.random`, which draws once per printing.
- The printings are loaded the first time any game asks for a token (the rich probe board has Saproling tokens), into a `HashMultimap` with an unsynchronised check-then-load. Two games that met a token at once could leave a printing listed twice or missing, and the map kept that for the rest of the program. That is why it showed only in a fresh program, and why later rounds in the same program repeated the first.
- `TokenDbConcurrencyTest` has eight threads load the same tokens into a fresh database at once. Without 0045 it failed twice out of two, with the map corrupted badly enough to throw `ArrayIndexOutOfBoundsException`. With 0045 it passes.
- Proof: before the fix, five fresh 4-thread runs of the 25-card subset gave three different results. After it, five gave the single-thread result, and the full probe (watcher and engines on) gave byte-identical TSVs in three fresh programs.

The speed suite and tournaments were exact before because by the time their timed games run, every token they use has already been loaded.

Ruled out on the way: the verdict watcher, the resource engines, deck plans, identity hash codes (`-XX:hashCode=2` still varied), undo snapshots under memory pressure (none were dropped) and the AI's 5-second time limit per decision. That limit is still wall-clock: a decision that runs out of time keeps the plays it approved so far. Raising it to 600 s did not remove the variation, so it was not the cause here, but on a heavily loaded machine it remains a possible source of difference.

`-Dbench.probe.logs=DIR` writes every probe game's log to `DIR`, for comparing two runs.

**Speed suite**, against the same day with changes 16 and 17 off: 19 of 22 games identical. The other three are Landing Party's games: it now casts U.S.S. Defiant, Mirror Migrant (an up-to enters trigger), and in one game plays a different land the turn before. The 19 unchanged games took 3.8% less time (noise). That day's "off" run was itself 8.8% slower than the previous baseline, with all 22 games identical: the machine was slower.

**Default: on.** `-Dbench.upToTargets=false` turns it off.

## Change 18: Auras and Equipment that attach to what they made (patch 0044, setting `aiAttachCreated`)

Six more of the user's Drive decks are now workloads:
- Kadena (face-down);
- The Necrobloom (dredge and landfall);
- Acererak (dungeons);
- Kenrith "Oops! All Cases";
- Omnath (fetch landfall);
- Felix Five-Boots (combat-damage triggers).

Forge has a script for every card in them. On the rich board, 30 of their 326 nonland cards were not cast and 36 permanents were never activated.

**Grouped by the evaluator that said no**, most refusals are right:
- counterspells and protection held with nothing to answer;
- graveyard cards with no lands in the graveyard (Life from the Loam, Splendid Reclamation);
- land-from-hand abilities with no land in hand;
- Cases not yet solved;
- the two Case enters triggers (3 damage, or 1 from each creature) find no creature they kill on the rich board, so holding them is right.

The one shared cause was in the Kadena deck. Cloudform manifests the top card of the library and attaches itself to it; Cryptic Coat does the same by cloaking. The attach step names the card the step before remembers. That card does not exist while the AI judges the trigger, so the attach failed and the permanent was held. Fifty-three scripts attach to a remembered card. Forge already allowed this when the step directly before makes a token or returns a card, but not for:
- manifest, manifest dread and cloak;
- amass;
- chains with a step in between (Cloudform's Aura conversion, Fractal Harness's counters, Helm of Kaldra).

**The change.** An attach that names a remembered card, without targets, is approved when an earlier step of the chain remembers what it put onto the battlefield: tokens, manifested, cloaked, amassed, returned or found cards.

**Fixture** (`AttachCreatedTest`): Cloudform, Cryptic Coat and Killer's Mask on the rich board. Stock: held. With the setting: cast, and attached to the face-down card.

**Probe** (`research/results/probe/attach-created-{off,on}.tsv`, the 56 cards whose scripts attach to a remembered card, one thread):
- Cast: 42 → 52. The newly cast are Cloudform, Lightform, Rageform, Cryptic Coat, Killer's Mask, Cursed Windbreaker, Conductive Machete, Dissection Tools, Fractal Harness and Goblin Plate Mail.
- None lost.
- The four still held need a target the board lacks.

The baseline probe of all 11 custom decks with this change is `research/results/probe/custom-rich.tsv`: 578 cards, 48 not cast, 102 permanents never activated.

**Speed suite**, against change 17's run: 19 of 22 games identical. In the other three, Quantum Quandrix casts Fractal Harness. Against the same day with the switch off, the unchanged games took 1.6% less time with it on (noise).

**Default: on.** `-Dbench.attachCreated=false` turns it off.

## Change 19: lands chosen for landfall (patch 0046, setting `aiLandfallLands`)

From here the work moves from "is the card played" to "does the AI use what the deck is built around". The Omnath and Necrobloom decks are built on lands as resources: fetchlands for extra landfall, extra land drops, lands replayed from the graveyard, dredge. Eighteen one-turn situations from those decks (`LandStrategyTest` keeps ten of them) checked whether the AI exploits each interaction. The opponents are idle; P0 starts in its first main phase, or its upkeep for dredge.

| interaction | situation | stock AI | verdict |
|---|---|---|---|
| extra land drops | Azusa, three lands in hand | plays all three | right |
| landfall sequencing | Omnath and Exploration, a fetchland and a Forest in hand | plays both and cracks the fetch: three triggers, 4 life, {R}{G}{W}{U}, then 4 damage to each opponent | right |
| commander-dependent land choice | Omnath, one land drop, a fetchland or a Forest | plays the Forest: one trigger | **wrong, fixed here** |
| the same, no landfall card | no payoff, a fetchland or a Forest | plays the Forest | right (nothing to gain) |
| lands from the graveyard | Crucible of Worlds or Ramunap Excavator with a fetchland in the graveyard | plays it from the graveyard and cracks it: two Omnath triggers, two Necrobloom Plants | right |
| dredge selection | Life from the Loam and three lands in the graveyard, draw step | dredges Loam, casts it, plays a land it returned | right |
| dredge selection | The Necrobloom (lands in the graveyard have dredge 2), draw step | dredges a land and plays it: a Plant | right |
| fetchland timing | a fetchland on the battlefield at 1 life | does not crack it | right |
| fetchland timing | Lotus Cobra, a fetchland on the battlefield | cracks it for the Cobra mana | right, though nothing in hand could use the mana |
| land tutors | Nature's Lore or Three Visits with Omnath, W and G lands in play | takes Breeding Pool, tapped | acceptable; Ketria Triome would add both missing colours |
| land tutors | Crop Rotation with Omnath | sacrifices a Forest for Ketria Triome | right |
| resource recovery | Necrobloom and Life from the Loam | returns Swamp, Swamp and Tranquil Thicket and plays a Swamp | weak: Necrobloom's Zombies need lands with different names |

**The one shared cause.** Forge picks the land to play by its mana and colours ("TODO handle fetchlands" in `AiController.chooseBestLandToPlay`). A fetchland makes no mana itself, so it lost to a basic even when it meant a second landfall trigger. The same choice affects every deck with Lotus Cobra, Scute Swarm, Omnath, Tireless Tracker or another "whenever a land you control enters" card.

**The change** (`forge.ai.LandfallLands`). It applies while the player controls a permanent with a trigger on a land it controls entering. A land that puts another land onto the battlefield this turn is played before one that does not:
- a fetchland it can activate now, with no mana cost and not entering tapped;
- or one that sacrifices itself as it enters and fetches (Brokers Hideout and the other New Capenna lands).

Both only when the library holds a land the ability can find, and its life cost leaves the player alive. Among several such lands, Forge's usual choice decides.

The eighteen situations are in `bench/scenarios/land/`; `ScenarioFilesTest` plays a folder of them (`mvn -o test -Dtest=ScenarioFilesTest -Dscen=$PWD/../bench/scenarios/land`, from `engine/`).

**Fixtures** (`LandStrategyTest`):

| situation | stock | with the setting |
|---|---|---|
| Omnath, fetchland or Forest | 1 trigger | 2 triggers; the {R}{G}{W}{U} pays for Hill Giant and all four lands stay untapped |
| Necrobloom, Brokers Hideout or Forest | 1 Plant | 2 Plants |
| Lotus Cobra, fetchland or Forest | 1 mana | 2 mana |
| negative: Misty Rainforest with no Forest or Island in the library | | plays the Forest |
| negative: Omnath at 1 life | | plays the Forest |
| negative: no landfall card | | plays the Forest |

Five more tests keep the interactions that already worked: the Exploration line, Azusa, Crucible and Ramunap, Loam and Necrobloom dredge, and no fetch at 1 life.

**Speed suite**, against the same day without it (change 0045's run):
- 20 of 22 games identical.
- The other two are this choice in precons: Landing Party plays Terramorphic Expanse with Scute Swarm out, and Blight Curse plays Evolving Wilds with a proliferate-on-landfall permanent. Same winners.
- Time −3.2% (noise).

**Default: on.** `-Dbench.landfallLands=false` turns it off.

**Still open:**
- Life from the Loam picks the lands to return without regard to The Necrobloom's different-names condition or to cycling lands.
- Land tutors take the first good land rather than the one that adds the most missing colours.
- A fetch is cracked for Lotus Cobra mana even when nothing can use it, which costs life for no gain.

## Change 20: strategies of the custom decks, and attacking an open opponent (patch 0047, setting `aiOpenDefender`)

One-turn situations from the Acererak, Kadena, Felix and Kenrith (Cases) decks check the deck's plan, not single cards. The situations are in `bench/scenarios/strategy/`. P1 has a Hill Giant; P2 and P3 have no creatures and are idle.

| deck plan | situation | stock AI | verdict |
|---|---|---|---|
| Acererak: recast while reductions make it cheap | Jet Medallion and Heartless Summoning (Acererak costs {B}), four Swamps | casts it 5 times: 5 ventures, the dungeon's Treasure paying for the fifth | right |
| the same, at full cost | six Swamps | casts it twice | right |
| Kadena: the first face-down spell each turn costs {3} less | Kadena, two lands, three morph cards | casts one face down for free and draws | right; it then turns Nantuko Vigilante face up with nothing to destroy, {1}{G} for nothing |
| Felix Five-Boots: combat-damage triggers fire twice | Looter il-Kor (shadow), Thief of Sanity (flying), Hill Giant | attacks with all; each trigger fires twice | right |
| Case of the Gateway Express: three creatures attack | three small creatures | attacks no one | **wrong, fixed here** |
| Case of the Burning Masks: three sources deal damage | three small creatures | attacks no one | **wrong, fixed here** |
| Case of the Crimson Pulse: no cards in hand at the end step | Hill Giant and a land in hand | plays both: solved | right |
| Case of the Ransacked Lab: four instants or sorceries this turn | Ponder, Preordain, Brainstorm, Opt | casts three, keeps Opt for later: not solved | **wrong, open** |
| Case of the Uneaten Feast: gain 5 life | four castable creatures | casts four (the most it can): 4 life | right |

**The shared cause of the two Case misses** is not the Cases. Forge chooses one opponent to attack, the one with the strongest board (P1 here), and plans every attacker against that opponent. When attacking P1 was bad (2/2s into a Hill Giant), it attacked no one, though P2 and P3 had no creatures at all. Without the Case the same board attacks no one either. This is general multiplayer combat: every turn where the preferred opponent has good blockers.

**The change.** When the attack planned against the preferred opponent comes out empty, the AI plans it once more against an opponent who:
- has no untapped creature that can block;
- can be attacked by one of the AI's creatures;
- can lose life.

Among those, it picks the strongest board. The second plan is Forge's full attack logic, so it still keeps the blockers it needs. The cost is one more attack plan, only on turns that would otherwise have had no attack.

**Fixtures** (`DeckStrategyTest`):
- Acererak recast 5 times with reductions, 2 at full cost. Kadena's free face-down spell and draw. Felix doubling Looter il-Kor and Thief of Sanity.
- Gateway Express: stock 0 attackers, unsolved; with the setting 3 attackers at P2, solved. Burning Masks solved and used. Crimson Pulse solved.
- Negative: no attack when every opponent has a blocker.
- Negative: P0 at 5 life with three Hill Giants opposite. The AI sends at most one creature at the open opponent and keeps enough blockers to survive.

**Speed suite**, against change 19's run. This changes play broadly:
- 21 of 22 games play differently; 8 have the same winner.
- Attack declarations per turn: 0.358 → 0.423.
- Combat damage to players: 3,707 → 3,799.
- Games are shorter, 51.6 → 49.6 turns on average, so the suite took 409 s instead of 433 s (−5.6%).
- Attack-decision time: 7.7 s in total instead of 8.8 s; median 6.7 ms instead of 6.1 ms.
- Tournament results from earlier builds are not comparable. The 200-game tournament suite (about 11 minutes, over the 5-minute limit) has not been rerun.

Two earlier fixtures turn it off to measure only their own mechanic. In both, the new behaviour is the right call or a trade-off:
- Fiery Confluence: P0 also attacks the open P2.
- Seven of Nine attacks the open P1 instead of tapping to loot.

**Default: on.** `-Dbench.openDefender=false` turns it off.

**Still open:**
- Case of the Ransacked Lab. Instants are held for later even when casting them now completes a "this turn" condition checked at the end step. That would need the AI to read the Case's solve condition.
- Kadena: a face-down creature is turned face up for an effect with nothing to affect.
- A creature with a useful tap ability (Seven of Nine) may now attack an open opponent instead of using it.

## Change 21: contextual action values (patch 0048, settings `aiThresholds`, `aiTapAbilityValue`, `aiTriggerTargets`)

Whether the AI sees what an action is worth because of something else: what another permanent makes of it, what it completes, and what else the same creature or mana could do. The 26 one-turn situations are in `bench/scenarios/value/`; the "x-" ones are negative cases. Five decks were imported from Drive for this round: Hylda, Eriette, Baylen, Kilo and the Wandering Minstrel. All 100 cards of each have Forge scripts.

**Audit, every default on before this change:**

| situation | what the AI did | verdict |
|---|---|---|
| Maze's End and nine different Gates, the tenth in the library | waits for the end step before its next turn | **wrong, fixed** |
| Case of the Ransacked Lab, three spells cast, Opt in hand | keeps Opt for an opponent's turn: not solved | **wrong, fixed** |
| Seven of Nine, an opponent with no blockers | attacks for 1 instead of looting | **wrong, fixed** |
| Willbreaker with Goldmeadow Harrier, or with Prodigal Sorcerer | never points either at an opposing creature | **wrong, fixed** |
| Eriette, the Beguiler with Flight of Fancy, an opponent's Hill Giant (mana value 4) | enchants Eriette | **wrong, fixed** |
| Kadena: Nantuko Vigilante face down, nothing to destroy | pays {1}{G} to turn it up, though a second face-down spell was castable | **wrong, fixed** |
| Hylda with Goldmeadow Harrier and Icy Manipulator | taps both opposing creatures and pays {1} for each trigger | right |
| Lumen-Class Frigate, two creatures that can't attack well | stations with both, 1 → 7 counters | right |
| Life from the Loam, Divination in hand, no blue source | returns the Island and casts Divination | right |
| the same, with Mind Rot in hand too | returns Swamp, Forest and Island | right |
| Nature's Lore with blue spells in hand | Breeding Pool; enters tapped, since the mana could not have cast anything | right |
| Baylen and three tokens | attacks with Baylen, taps the tokens to draw | right |
| Anje Falkenrath, Fiery Temper in hand | casts Temper for its full cost | wrong in the fixture only: Forge's madness logic (change 14) needs a madness deck, and the fixture's library is not one |
| Kilo with Relic of Legends and charge counters | never taps Kilo for mana to proliferate | open |
| Lotus Cobra and a fetchland, nothing to spend the mana on | cracks the fetchland: 1 life for mana it loses | open, minor |

The earlier notes that Life from the Loam returns duplicate lands and that land tutors choose poorly did not hold up. When the hand needs a colour, the missing land is chosen. When nothing is needed, the choice does not matter.

**What changed.** Each part is a small check in `forge.ai.ContextValue` that reads triggers and counts already on the battlefield. Nothing is played out.

- **Thresholds** (`aiThresholds`):
  - Maze's End is activated whenever the Gate it fetches makes ten different Gates. That wins the game.
  - A non-targeted instant or sorcery is cast in the AI's main phase when it counts toward an end-step condition of the AI's ("four or more instant and sorcery spells this turn"), and the spells it can still cast reach that count. This bypasses the spell's usual timing.
- **Tap ability against attacking** (`aiTapAbilityValue`). Forge already keeps a creature home for its tap ability, but only for the 88 creatures whose script carries a NonCombatPriority hint. A creature without the hint now stays home when all of these hold:
  - it has a tap ability it can pay for, with a target if it needs one;
  - that ability is worth at least the damage it would deal;
  - the damage would not kill the weakest opponent;
  - the attack does not set off a trigger of its own (an attack or combat-damage trigger, or a tapped trigger like Kilo's).

  The ability's worth is a small table in points of damage. A card drawn is 2 and a loot 1. Damage is its amount, or 3 if it can kill a creature. Taking or destroying a permanent is 4, a token 2, anything else 1. Attacking taps the creature until the AI's next untap step, so attacking costs every use of the ability until then.
- **Targets that set off the AI's triggers** (`aiTriggerTargets`):
  - **Willbreaker** ("whenever a creature an opponent controls becomes the target of a spell or ability you control, gain control of it"): an ability that does no harm to a creature once it is the AI's is aimed at the best opposing creature it can target. That means tap, untap, a pump, a +1/+1 counter, or damage the creature survives.
  - **Eriette**: an Aura goes on the best opposing permanent it can take.
  - **Face-down creatures**: one is not turned face up for a "when turned face up" trigger that has nothing to target, unless it is in combat.

**Fixtures** (`ContextValueTest`, each with the setting off and on):

| situation | off | on |
|---|---|---|
| Maze's End, nine Gates | no win | wins this turn |
| Ransacked Lab | Opt held | Opt cast, Case solved |
| Seven of Nine, open opponent | attacks for 1 | loots |
| Willbreaker with Harrier, then with Sorcerer | Serra Angel stays with P2 | P0 takes Serra Angel |
| Eriette with Flight of Fancy | Hill Giant stays with P1 | P0 takes Hill Giant |
| Kadena | Vigilante turned up for nothing | a second face-down creature cast for {3} instead |

Negative cases, with every default on:
- Eight Gates: Maze's End keeps its usual timing.
- Only Opt and Brainstorm, which can't make four: Opt is still held.
- Seven of Nine attacks when the open opponent is at 1 life.
- Niv-Mizzet, the Firemind attacks (4 damage is worth more than a card).
- Willbreaker does not take a creature that its Sorcerer's 1 damage would kill. It pings it as removal, as before.
- Without Eriette, Flight of Fancy goes on the AI's own creature.
- With an opposing Sol Ring, Vigilante is turned up and destroys it.

**Interaction with change 20.** UpToTargetsTest no longer turns off the open-opponent attack: with every default on, Seven of Nine loots instead of attacking the open player, which was the trade-off change 20 recorded. RepeatModesTest still isolates its mechanic. Its extra attack at the open P2 is intended, but it changes the life total the test measures. DeckStrategyTest's Kadena check now allows the second face-down spell.

**Speed suite**, against change 20's run:
- With all three settings off: 22 of 22 games identical.
- With them on: 12 of 22 identical, 19 with the same winner, game time 409 s → 399 s (−2.5%), the same number of turns (1,091 → 1,093).

The first changed decision in each game:

| game | first change | kind |
|---|---|---|
| 102, 162 | Emry, Lurker of the Loch stays home and is used for its ability (once instead of never; 5 times instead of 3) | intended |
| 1, 182 | Master Transmuter stays home and is activated (2 times instead of 1) | intended |
| 63, 110, 130, 154, 171, 173 | another seat's play or attack target, after an earlier change in what a creature did | consequence |

- Combat damage to players fell from 3,799 to 3,150 and attack declarations per turn from 0.420 to 0.407. Most of the damage difference is three games that went another way: game 130 alone fell from 661 to 245, mostly Phyrexian Beast tokens that have no tap ability.
- No illegal action or exception in any log.
- Run-to-run timing varies by up to 8% between runs of the same build: the run with the settings off took 442 s, the one with them on 399 s.

**Default: on**, all three. `-Dbench.thresholds=false`, `-Dbench.tapAbilityValue=false`, `-Dbench.triggerTargets=false` turn them off.

**Still open:**
- **Kilo** with Relic of Legends: tapping a creature for mana to set off its tapped trigger is not considered. Kilo does proliferate when it attacks or crews or stations, and the AI stations.
- **Madness** with a lone madness card: the madness logic (change 14) needs a madness deck. A real Anje deck has one.
- **Lotus Cobra**: a fetchland is cracked for mana with no use.
- **Ability values**: the table is coarse. Krenko-style token makers are worth 2 whatever the count, and a creature held back for an ability the AI's own logic then declines to use loses its attack for nothing.
- **Hylda**: tappers are used after combat rather than to clear blockers first. The triggers are still collected.

## Change 22: costs with a benefit of their own, and tapping a blocker before combat (patch 0049, settings `aiCostBenefits`, `aiSequencing`)

Some costs are worth paying for their own sake: tapping Kilo, Apogee Mind proliferates, and a Clue that is about to be sacrificed can still tap for mana. Some actions are worth more in a particular order, such as tapping a blocker before attacking rather than after. The situations are in `bench/scenarios/sequencing/`; the "x-" ones are negative cases.

**Audit, every default on before this change:**

| situation | what the AI did | verdict |
|---|---|---|
| Kilo and Relic of Legends ("tap an untapped legendary creature you control: add one mana"), charge counters out, the end step of the player before the AI | Kilo stays untapped, though it untaps in the AI's untap step | **wrong, fixed** |
| Kilo enchanted with Freed from the Real ({U}: untap), Relic of Legends, Darksteel Reactor at 12 | nothing: Relic's blue untaps Kilo and each tap proliferates, so the Reactor reaches 20 and wins | **wrong, fixed** |
| Jaheira, Friend of the Forest ("tokens you control have {T}: add {G}"), two Clues, two Forests | cracks one Clue with the Forests: 1 card | **wrong, fixed**: each Clue taps for {G} toward its own {2}, 2 cards |
| Jaheira, two Treasures, a Forest, Centaur Courser in hand | casts Courser with Jaheira's {G} from the Treasures, keeping both | right |
| Hylda of the Icy Crown and Icy Manipulator, a Craw Wurm for each opponent | keeps Icy for an opponent's turn and does not attack | **wrong, fixed**: Forge taps blockers on its own turn only for an aggressive AI profile |
| Krenko, Mob Boss with three Goblins, open opponents | attacks for 3; its tap makes four tokens | **wrong, fixed**: change 21 valued every token ability at 2 |

**What changed.** All of it is in `forge.ai.ContextValue`; nothing is played out.

- **Tap triggers as a cost benefit** (`aiCostBenefits`). A permanent's tap is worth something when one of the AI's "whenever this becomes tapped" triggers sees it (Kilo's proliferate, a draw, a token, counters). A proliferate counts only if there is a counter it would add to, and a draw only if the library has more than 7 cards.
  - A cost that taps "an untapped creature you control" picks such a creature first.
  - A mana ability that taps one is activated at the end step of the player before the AI. The creature untaps in the AI's untap step, so the lost mana costs nothing. Not at any other end step: the creature would stay tapped through other opponents' turns.
  - With an untap ability that costs one mana the tap makes (Freed from the Real on Kilo, tapped by Relic of Legends), the AI goes round, one step at a time at an empty stack in its own main phase:
    - it stops when the trigger is worth nothing more, or after 40 rounds a turn (Forge's existing runaway-loop limit);
    - the untap is paid only with the mana of the tap, so the loop never spends a land;
    - this is not part of `LoopRunner`, which runs only with Monte Carlo or `surePlays`.
- **A permanent sacrificed for its own ability pays toward it** (`aiCostBenefits`). Forge never used the source of an ability to pay for it. When the ability sacrifices its source and the source can tap for mana without being sacrificed (a Clue with Jaheira), that mana goes first. Mana is paid before the sacrifice, so this is legal.
- **Token abilities by count** (`aiCostBenefits`). In the tap-ability-or-attack comparison of change 21, a token ability is worth 1 point plus 1 per token (Krenko with three Goblins makes four, so 5 points), not 2 points whatever the count.
- **A declined ability stops holding the creature back** (`aiCostBenefits`). If a creature was kept home for its tap ability and none of its abilities was activated by its next attack, the AI's own ability logic turned the ability down. The creature then attacks for two rounds of turns before it can be held again.
- **Tap the only blocker before combat** (`aiSequencing`). On the AI's own turn before attackers are declared, a tap ability with a reusable cost (Icy Manipulator, Goldmeadow Harrier) is aimed at an opponent's only untapped creature that could block the AI's attackers. This applies only when those attackers have at least 2 power against that opponent. Spells are excluded: a Dispatch cast without metalcraft only taps a creature, which wastes a card.

**Fixtures** (`SequencingTest`, each with the setting off and on):

| situation | off | on |
|---|---|---|
| Kilo, Relic, Darksteel Reactor at 3: from P3's main phase through the AI's turn | Reactor 4 (Kilo's attack) | Reactor 5 (Relic at P3's end step, then the attack) |
| Kilo, Freed from the Real, Relic, Reactor at 12 | no activation | 8 rounds, Reactor at 20: P0 wins |
| Jaheira, two Clues, two Forests | 1 Clue cracked | 2 |
| Krenko with three Goblins | attacks | stays home and makes 4 Goblins in the next opponent's turn |
| Hylda, Icy Manipulator, one Craw Wurm each | no tap, no attack | taps P1's Craw Wurm, Hylda's trigger puts a counter on her, she attacks P1 for 4 |

Negative cases, with every default on:
- At P1's end step, Relic does not tap Kilo: it would stay tapped for two turns.
- Freed from the Real with no counters out: no loop.
- Two Craw Wurms for each opponent: Icy is not used before combat and Hylda does not attack.
- Jaheira with Treasures: neither is sacrificed.

**Speed suite**, against change 21's run:
- With both settings off: 22 of 22 games identical.
- With them on: 21 of 22 identical. In game 62, Zimone, Quandrix Prodigy attacks: it had been kept home for an ability that the AI then did not use. The game went 4 turns longer and the seat that won changed.
- The first build also aimed Dispatch at a blocker in game 74 (no metalcraft: a card spent to tap). Spells were then excluded and the game is identical again.
- No illegal action or exception in any log.
- Game time (summed): 370.5 s with the settings on, 359.1 s with them off on the same day (+3%, within the run-to-run noise of up to 8%).

**Default: on**, both. `-Dbench.costBenefits=false` and `-Dbench.sequencing=false` turn them off.

**Still open:**
- The declined-ability memory is per game. It is not checked by a fixture: it needs a game long enough for the AI to decline the ability.
- A finite tap and untap, where the untap costs more than the tap makes, is not taken: that would trade mana for one trigger, and the AI has no measure of that trade yet.
- Sacrificed permanents chosen for another ability's cost (a sacrifice outlet) are not tapped for mana first. Only the source of the ability is.

## Change 23: real decklists in scenarios, madness with Anje's deck, and Alaundo's untap chain (patch 0050, setting `aiEngineCoverage`)

**Scenarios with the real deck.** A scenario's library can now be `$DECK:name`: the main list of `decks/custom/name.txt`. Forge reads the deck plan from all of a player's cards, including madness (change 14) and the combos, so a behavior that depends on what the deck is for is only tested with the real list. (`bench.Scenario` loads scenarios for `ScenarioFilesTest` and `SequencingTest`. Split cards such as the Pathways are entered by their front face.)

**Anje Falkenrath with her deck** (`anje-full-madness`, 33 madness cards):
- Anje discards Fiery Temper and casts it for {R}, killing the Hill Giant.
- With five lands and Hill Giant in hand, the AI casts both: {R} goes to the madness cost, the rest to Hill Giant.

Change 21's open item was a fixture artifact, as noted there. These two are regression checks now.

**Alaundo the Seer** (`alaundo-apocalypse-engine`, with Seeker of Skybreak and Kiora's Follower in play). Alaundo was never activated: not in the AI's turn, and not at any opponent's end step over four turns.
- **Cause.** The ability ends with "remove a time counter from each other card you own in exile", which is Forge's RemoveCounterAll. Forge maps that to `CannotPlayAi`, and a refused part vetoes the whole ability.
- **Fix** (`CountersRemoveAllAi`, setting `aiEngineCoverage`). Removing time counters from the AI's own cards is approved: its exiled cards come sooner. So is removing counters from opponents' cards when those counters are not negative for them. Everything else is refused as before (20 cards use RemoveCounterAll).
- **Result with the fix.** Alaundo is activated 6 times in one main phase:
  - Seeker of Skybreak, Kiora's Follower and Aphetto Alchemist each untap him after he has been used;
  - the untappers he exiles are cast free when their last time counter comes off, and join the chain.

Nothing else was needed for the order "use, then untap".

Other API types mapped to `CannotPlayAi` were counted. Only ManaReflected (23 cards, used as mana abilities, which this check does not reach) and a handful of control-exchange effects remain, so no further change was made.

**Fixtures** (`SequencingTest`):

| situation | off | on |
|---|---|---|
| Alaundo, Seeker of Skybreak, Kiora's Follower, the real deck | 0 activations | 6 activations, 5 untaps of Alaundo |
| Anje, Fiery Temper, the real deck | (already right) Temper cast for its madness cost | |
| Anje with five lands, Temper and Hill Giant | (already right) both cast | |

**Speed suite**, against change 22's run with the setting on: 22 of 22 games identical (no deck in it uses the effect), 370.5 s → 368.2 s.

**Default: on.** `-Dbench.engineCoverage=false` turns it off.

## Change 24: combo pieces from the deck's own combo list, and damage at any opponent's creatures (patch 0051, settings `aiComboPieces`, `aiDamageAnyOpponent`)

**Deck combos for tutors and casting** (`forge.ai.simulation.ComboPieces`, setting `aiComboPieces`). Each deck's own combo list (Commander Spellbook combos whose cards are all in the decklist, `Game.AI_DECK_COMBOS`) was only used to weigh threats. Forge's tutors looked at its own combo plans and at `ai-combos.txt` only.
- **Tutors.** When a combo of the deck is one card short, that card is what a search picks. This comes after Forge's own plans and the catalogued combos. A win comes before a lock, a lock before infinite mana, and infinite mana before other value; ties go to the cheaper card. Lands are never picked this way. Available means on the battlefield, in hand or in the command zone.
- **Casting.** A permanent in hand that makes a win or a lock whole with the permanents already in play is cast in the AI's main phase, if it can be paid for now and the usual loop check approves it (VetoLog `combo-piece`).
- **Common pieces.** A card that is in many of the deck's combos (a mana rock, Basilisk Collar) counts only for a combo it actually completes, never as half of one.

Tazri's deck (`tazri-sniper-division`) with Goblin Sharpshooter in play: Fabricate used to fetch Marvin, Murderous Mimic. It now fetches Basilisk Collar, and the Collar is cast once it can be paid for. Without the Sharpshooter the Collar completes nothing, so it is not fetched.

**Damage at any opponent's creatures** (`DamageDealAi`, setting `aiDamageAnyOpponent`). Forge picks creature targets for damage only among the creatures of one opponent, the one with the least life. When that opponent had nothing worth killing, the damage went to that player, or nowhere if a creature target was required, with the other opponents' creatures in play. With the setting on, those other opponents' creatures are also considered:
- after that opponent's creatures, never instead of them;
- after Forge's own check for whether the damage is better spent on the player (`shouldTgtP`, e.g. lethal damage);
- for a mandatory trigger, also when Forge would otherwise have chosen one of the AI's own creatures.

With Basilisk Collar, Goblin Sharpshooter stopped once the first opponent's creatures were dead. It now clears the whole table.

**Fixtures** (`ComboPiecesTest`, `bench/scenarios/combo/`, with P0's library and combo knowledge built from the real decklist):

| situation | off | on |
|---|---|---|
| Tazri's deck, Goblin Sharpshooter in play, Fabricate | another artifact fetched | Basilisk Collar fetched and cast |
| the same with no Sharpshooter (`x-`) | | the Collar is not fetched |
| Goblin Sharpshooter with Basilisk Collar, three opponents with 1-toughness creatures | 3 opposing creatures left | 0 |

**Speed suite**, against change 23's run:
- **Both settings off:** 22 of 22 games identical.
- **Combo pieces on, damage targeting off:** the same 5 games differ as with both on, so combo pieces changed none of them; no deck in the suite reaches a one-card-short combo with a tutor or the last piece in hand.
- **Both on:** 17 of 22 games identical; the same winner in 19. Games that ended the same way took 0.4% longer (noise). The off run of the same build was +2.2% on identical games.

Each of the five changed games, from its first different line:
- **Game 102: intended.** Alibou's trigger (6 damage) kills Y'shtola, another opponent's commander, instead of going to the face of the weakest opponent, who was at 30 life.
- **Games 2, 162, 134 and 190: knock-on effects.** Their first difference is a land fetched with Wood Elves, a land played, a block or a spell cast, none of them a damage choice. The damage AI rolls `MyRandom` (DamageDealAi's hold and play chances) once it has a creature target. Considering more opponents' creatures finds a target more often, so the random sequence shifts and later choices follow it. These are not decisions the change makes.

**Default: on** for both. `-Dbench.comboPieces=false` and `-Dbench.damageAnyOpponent=false` turn them off.

**Not done:**
- Combos two cards short. Fetching one piece of those would overvalue common pieces; that is the risk point 4 of the phase names.
- Instants and sorceries that complete a combo. Only permanents are cast early.

## Milestone: every current default against M0, side by side (after change 24)

M0 (commit 950dc25, which was 7a715ab before the history was rewritten to drop attribution lines) was rebuilt in a separate tree with its own Maven repository, and run on the same machine on the same day as the current build. The rebuilt M0 plays all 22 games of the speed suite exactly as the original reference run (22 of 22 identical logs). Today's machine is faster: the same M0 games took 463.6 s instead of 546.3 s, so only same-day numbers are compared. 22-game suite in the order M0, current, current, M0; engine suite once each. Every run was under five minutes.

**22-game suite** (`bench/speed-suite.json`), the mean of two runs per build:

| | M0 | current defaults | change |
|---|---|---|---|
| ordinary games, summed | 90.5 s | 87.0 s | −3.9% (target +3%, ceiling +5%) |
| expensive games, summed | 188.6 s | 136.3 s | −27.7% (target +5%, ceiling +15%) |
| pathological games, summed | 174.5 s | 104.1 s | −40.3% |
| all games, summed | 453.7 s | 327.4 s | −27.8% |
| wall time | 115.3 s | 85.9 s | −25.5% |
| P95 game | 47.5 s | 29.0 s | −39% (target +10%, ceiling +20%) |
| time per game turn | 0.409 s | 0.301 s | −26% |
| heap after collection (4 games at once): median / P95 / max | 1,289 / 2,095 / 2,267 MB | 1,053 / 2,382 / 2,446 MB | −18% / +14% / +8% |
| games ended by the action limit | 1 | 0 | |

Same-build repeats differed by 4.3% (M0) and 2.5% (current), and both reproduced their own games exactly.

**Engine suite** (`bench/speed-suite-engines.json`, 32 games, one run each): 479.5 s → 463.9 s (−3.3%); wall time 127.4 s → 120.5 s; 0.289 s per game turn for both; P95 game 28.8 s → 38.5 s (+34%); one draw (none in M0).

**Reading it.**
- No game of either suite plays as it did in M0 (0 of 22, 1 of 32), so these numbers are not the cost of the AI code alone. They also contain the games being different: other boards, other lengths.
  - In the 22-game suite the pathological games are as long in turns as before (198 → 201) but 41% cheaper per turn.
  - So the boards that made them pathological are no longer reached in the same way. The AI changes did not make Forge faster.
- What the results do show: across the whole set of defaults, nothing has piled up that a tournament pays for.
  - Every 22-game budget line is well below its target.
  - The median heap is lower.
- **Over budget, and open:**
  - The P95 heap is 14% higher, between the memory target (+5%) and the ceiling (+15%).
  - The engine suite's P95 game is 34% higher, in a single run. Its slowest games are different games from M0's, so this is not a slower code path that has been located.
  - Both are recorded as open items for the next performance pass.
  - Neither repeats the tournament suite (over five minutes, not run).

## Audit: which planning components need Monte Carlo

| component | rollouts, clock or game copies? | how it is gated | finding |
|---|---|---|---|
| `DeckPlan`, `ComboPlan`, `CommanderPlan` | none | not gated: already used by the normal AI (land choice, outlet and payoff timing, protected cards) | nothing to enable |
| `LoopRunner` (the loops of `ai-combos.txt`: Heliod + Ballista, Mikaeus + Triskelion, mana loops, ...), `VaultLoop`, `ConsultationWin`, `DoomsdayPile`, `WillReplay`, `OathTiming`, `DreadReturnWin`, `DonateCombo` | none | configuration only: they sit in `AiController`'s `if (flatMc)` block but return before any rollout | enabled by `Game.AI_SURE_PLAYS` (patch 0031) |
| `ComboAssembly` (casting a catalogued combo's pieces once all are in hand or play) | none | configuration only | own switch `Game.AI_COMBO_ASSEMBLY`: with the 2,176 Commander pairs it reorders ordinary plays (a Sol Ring of some pair) |
| `AffinityPlan` (inside `LoopRunner`) | none | | a cast order for 60-card Affinity decks, written for the rollouts ("the order they would have to find by luck"). It took over the artifact precon's turns (Sol Ring, Thran Dynamo, creatures). Now Monte Carlo only |
| `AntiCombo` | none, but it is a term of the rollouts' evaluation | algorithmic: nothing outside the rollouts reads it | its non-Monte-Carlo counterpart for removal is `ComboTargeting` (patch 0030) |
| `StormSolver` | wall clock (`nanoTime`) and game copies | algorithmic | left with Monte Carlo; a deterministic budget would need its search rewritten |

**Sure plays without Monte Carlo** (`aiSurePlays`, `-Dbench.surePlays=true`; patch 0031):

- Fixture `SurePlaysFixturesTest`: Heliod, Sun-Crowned + Walking Ballista (2 counters) on P0's board. The stock AI pinged 0 times. With sure plays, `LoopRunner` goes round the loop: 40 pings, one opponent dead. It stops when that opponent is dead: the loop plans were written for two-player games, and the next opponent is a follow-up.
- 22-game suite: 17 of 22 games identical, one winner changed, deck points p = 1.00. The 17 identical games took 9–12% less time in two runs, which is machine noise, so there is no measurable cost. What changed games: 5 fetch lands held for a landfall turn (`LandfallGuard`, in the held-for-loop veto), one ElfLoop step on Mirror Entity, and two games where the change could not be traced to a logged play.
- With `ComboAssembly` as well (before Affinity was gated): 13 of 22 games changed, mostly mana rocks cast early as pieces of bracket pairs. It stays a separate switch.
- Decision: **off by default.** It is a clear win on the boards it is written for, but in this field it mostly changes timing heuristics (fetch lands) that nobody has measured as better.

## Budget ledger (cumulative against the reference)

| state | 22-game suite, summed | tournament wall time | games changed |
|---|---|---|---|
| reference (0028) | 546.3 s | 609.7 s | |
| + 0029, + 0030, both settings off (default) | 545.9 s (−0.1%) | not rerun; the 22 games are identical | 0 of 22 |
| + engines on | | 637.1 s (+4.5%, within run-to-run noise) | 3 of 200 |
| + combo targeting on | 502.6 s for the 21 unchanged games (−1.0%) | | 1 of 22 |
| + engines v2 on (change 3) | 22-game suite: wall time −11% (noise), 21 of 22 same winner | Ghave subset: −0.8% for the 41 unchanged games against engines off | 7 of 48 Ghave-deck games |
| + deck knowledge with combo targeting (change 5) | 21 of 22 identical against combo targeting alone | | 1 of 22 |
| + threat weights by kind (change 6) | 21 of 22 identical against change 5 | | 1 of 22 |
| all three on, the new default (change 7), against the same day with them off | ordinary +0.7%, unchanged expensive −1.0%, pathological −1.1%; P95 −4%; live heap −3.6% | not rerun (over 5 minutes); engine suite: unchanged games within ±4% noise, 1.1% measured engine cost | 2 of 22; 4 of 32 engine games |
| + multiplayer wipes (change 8), against the same day with it off | the 9 unchanged games, median of 3 alternated runs: ordinary −3.0%, expensive +4.3%, pathological +4.7%, all +3.3%; no retained data | not rerun; engine suite: 16 unchanged games +2.9% | 13 of 22; 16 of 32 engine games |
| + token fodder (change 9), against the same day with it off | 19 unchanged games: −4.5% (noise); no retained data | not rerun | 3 of 22 |
| + Toxic Deluge (change 8, second part), against change 9 | 22 of 22 identical (no deck plays it); +6.5% with no code path reached (noise) | | 0 of 22 |
| + optional sub-effects (change 10), against the same day with it off | 15 unchanged games: +4.6% (noise: the code runs only after a refusal) | | 7 of 22 |
| + X paid in life (change 11), against the same day with it off | 19 unchanged games +6.6% in one pair; 9 timing games, 4 alternated runs: −5.8% (noise) | | 3 of 22 |
| + harmless enters triggers (change 12), against the same day with it off | 14 unchanged games: +0.7% | | 8 of 22 |
| + repeated modes (change 13), against the same day with it off | 9 timing games, 4 alternated runs: −5.0% (noise; +8.4% in one off-then-on pair) | | 0 of 22; 2 of 32 engine games |
| + madness plays (change 14), against the same day with it off | 22 of 22 identical; +1.4% (noise) | | 0 of 22 |
| + free triggers (change 15), against change 14 | 19 unchanged games: −2.1% (noise) | | 3 of 22 |
| same build, changes 16–17 off, against change 15's run (machine check) | 22 of 22 identical; +8.8% (a slower machine that day) | | 0 of 22 |
| + shared draws and up-to targets (changes 16–17), against the same day with them off | 19 unchanged games: −3.8% (noise); with only change 16 and 17's first part, 22 of 22 identical at +1.0% | | 3 of 22 |
| + attach to what the ability made (change 18), against the same day with it off | 19 unchanged games: −1.6% (noise) | | 3 of 22 |
| + thread-safe token database (0045), against change 18 | 22 of 22 identical; +0.5% (noise) | | 0 of 22 |
| + lands chosen for landfall (change 19), against 0045's run the same day | 20 unchanged games: −3.2% (noise) | | 2 of 22 |
| + attacking an open opponent (change 20), against change 19 | 409 s instead of 433 s (−5.6%): games 4% shorter, attack decisions 7.7 s instead of 8.8 s | not rerun (over 5 minutes) | 21 of 22 |
| + contextual action values (change 21), against change 20 | 399 s instead of 409 s (−2.5%, within run-to-run noise); with the settings off, 22 of 22 identical | not rerun (over 5 minutes) | 10 of 22 |
| + cost benefits and sequencing (change 22), against change 21 | 370.5 s on, 359.1 s off the same day (+3%, noise); with the settings off, 22 of 22 identical | not rerun (over 5 minutes) | 1 of 22 |
| + engine coverage (change 23), against change 22 | 22 of 22 identical; 368.2 s (−0.6%) | not rerun (over 5 minutes) | 0 of 22 |
| + combo pieces and damage at any opponent (change 24), against change 23 | 359.1 s (−2.5%, noise; identical games +0.4%); with the settings off, 22 of 22 identical | not rerun (over 5 minutes) | 5 of 22 |
| **milestone: all defaults against M0, same day, side by side** | 453.7 s → 327.4 s (−27.8%; ordinary −3.9%, expensive −27.7%, P95 −39%); heap median −18%, P95 +14%; engine suite −3.3%, its P95 +34% (one run) | not rerun (over 5 minutes) | 22 of 22; 31 of 32 engine games |

## Patch 0029: game copies that outlive a commander

**Found by** the first engines-on tournament (`runs/tsuite-eng1`): 16 of 200 games ended in an error. Each one was thrown by `GameCopier` ("Couldn't map …") while the engine copied the game to measure an ability. The game copier wires each player's commanders, commander damage and effect cards (commander effect, monarch, ...) to their copies with the strict map, which throws for a card that isn't in the copy. Such cards exist:

- a commander that dealt commander damage, whose player has since left the game (CR 800.4a removes their cards, so they aren't copied);
- a commander or effect card in no copied zone.

`Player.copyCommandersToSnapshot` already skips a commander that maps to nothing ("Ceased to exist?"), but the strict map threw before it could.

**Change.** The copier now uses its existing lenient map for these references: by identity, then by id, else nothing. A commander effect that isn't found keeps the copy's own. Separately, the engine fails closed: if a copy throws anyway, the ability is left unmeasured and the normal AI decides.

**Evidence.**

- The 16 games, replayed with engines on: 15 wins and 1 turn limit, no errors.
- Regression test `gameCanBeCopiedAfterACommanderLeavesWithItsPlayer`.
- Default play: 22 of 22 games identical to the reference, twice: +6.1% and −1.5% summed time, the spread of same-build runs. Forge copies games only in its simulation code (Flat Monte Carlo, the solvers), which tournaments don't run by default.
- `scripts/test.sh` passes.
