# Rules engine evaluation: what Commander Bench reuses

The goal was to reuse an existing Magic rules engine rather than reimplement Magic. Forge met every requirement, so the bench is built on it. No limited-card prototype was needed.

## Candidates

| Project | License | Rules engine | Commander / multiplayer | Headless use | Custom pilot | Verdict |
|---|---|---|---|---|---|---|
| **Forge** (Card-Forge/forge) | GPL-3.0 | Yes, full | Yes; Commander game type with 4+ players; official precon lists bundled | Yes: games run in-process without the GUI (proven below) | Yes: subclass `PlayerControllerAi` per seat | **Used** |
| XMage (magefree/mage) | MIT | Yes, full | Yes | Client/server design; headless play is possible through its test framework, but it is heavier to drive | Possible via its player classes | Viable alternative; not needed |
| Magarena | GPL-3.0 | Yes | Two-player only | Yes | Yes | Rejected: no multiplayer Commander |
| Cockatrice | GPL-2.0 | No (virtual tabletop, no rules enforcement) | — | — | — | Rejected: no rules engine |

Only Forge was built and run here. The XMage, Magarena and Cockatrice rows come from their project documentation and repositories and were not tested.

## Forge: checked, not assumed

Pinned commit: `154fbc3cae08ba640b6d909ba9f4ccc023d0bc2b` (Forge 2.0.17-SNAPSHOT), set in `scripts/setup.sh`.

- **License.** GPL-3.0 (`vendor/forge/LICENSE`). Commander Bench links against Forge, so it is GPL-3.0-or-later. Card data (rules scripts) ships with Forge; card images are not used.
- **Card coverage.** 33,960 distinct cards have rules scripts. The importer resolves each decklist line against Forge's card database:
  - **Unsupported cards:** a name with no script is listed with its line number. The run is refused by default; "run without them" is allowed but flagged on every result.
  - **Cards the AI plays poorly:** Forge tags some cards `RemAIDeck` ("AI may play this poorly"). These are listed separately, because the rules work but the pilot's play may undersell them.
- **Headless simulation.** `ForgeRuntime.init()` sets a headless GUI interface and loads the card database (~5–8 s once per process). Games then run on plain threads with `java.awt.headless=true`. Forge's desktop launcher, its Sentry crash reporter and its UI are never started.
- **Determinism.** Forge draws all randomness from a thread-local `MyRandom`, which is seeded per game. The bench also fixes library order before opening hands are drawn.
  - **Wall-clock deadline found and disabled.** Forge's AI also stops evaluating after a deadline (`AI_TIMEOUT`, 5 s) and plays whatever it approved so far. Under CPU load this made precon-pod games diverge: the same seed replayed identically for 430 log lines, then the AI chose a different spell. The bench raises that deadline far above any real decision and keeps the time-budgeted Monte Carlo layer off; its own per-game timeout still applies.
  - **Games side by side.** Forge numbered spell abilities, triggers, replacement and static effects from JVM-wide counters (an unsynchronised `++maxId`), used those numbers for `equals`/`hashCode`, and kept one JVM-wide `AiCache` that every AI decision cleared. With several games in one JVM, each game's numbering and cache depended on the others, so a seed played differently with 3 games at once than alone (found when the in-game window, running 3 at once, disagreed with the command line). Patch 0003 gives each game its own numbering and AI cache (`forge.game.GameScope`, inherited by the threads the game starts); `EngineTest.podGamesDoNotDependOnOtherGamesRunningAtTheSameTime` checks that sequential and parallel runs give identical play logs.
  - **Turn limit, not a clock.** Pod games stop at a turn limit (default 25 rounds), which is deterministic. A wall-clock safety limit remains for stuck games; where it stops a game depends on machine load, so those games are reported separately as timeouts.
  - **Result.** The same seed gives an identical play log and identical metrics, for goldfish and pod games, in the game window or on the command line, at any number of games at once (only a game stopped by the wall-clock safety limit can end at a different point). This is tested (`EngineTest.sameSeedGivesIdenticalResults`, `EngineTest.podGameReplaysIdenticallyFromItsSeed`, `EngineTest.podGamesDoNotDependOnOtherGamesRunningAtTheSameTime`) and checked by `proof`.
  - **Log filtering.** The only lines removed are wall-clock "Match Duration" and Forge's end-of-match tally after the bench ends a goldfish game.
- **Custom pilot injection.** Each seat gets a `LobbyPlayer` whose `createIngamePlayer` returns our controller:
  - `PilotController` (extends `PlayerControllerAi`): objective steering, attack policy, loop guard. It falls back to Forge's AI for everything it does not decide.
  - `PassiveController`: never plays, attacks or blocks; declines optional actions.
  - `SeatedAiController`: Forge's AI, used for precon opponents.
- **Search support.** Forge's own `GameSimulator` (game copy + apply one play) verifies candidate plays before the pilot commits to them.
- **Observation.** Metrics come from Forge's event bus (`GameEventPlayerDamaged`, `GameEventCardChangeZone`, turn and phase events) and from state reads at each checkpoint.

## What is reused vs written here

| Reused from Forge (unchanged) | Written for the bench (`engine/src/main/java/bench`) |
|---|---|
| Complete rules: casting, the stack, triggers, replacement effects, layers, combat, state-based actions, commander rules | `DeckImport`: plain-text decklists (Moxfield/Archidekt/MTGA/Forge styles) with unsupported-card reporting |
| 33,960 card scripts, token scripts | `TrialSetup`: seeded library order, opponent can't-lose effect, inert interaction targets, test fixtures |
| Forge AI (`PlayerControllerAi`, AI profiles) for unsteered decisions and precon opponents | `PilotController`, `Steering`, `Estimator`: objective steering, "best found" plan variants |
| `GameSimulator` / `GameCopier` for look-ahead | `LoopGuard`: demonstrated-loop detection and caps |
| Official Commander precon decklists (`res/quest/commanderprecons`, 184 decks at this commit) | `MetricsTracker`, `StateMetrics`: the metric definitions |
| Event bus, game log | `GoldfishRunner`, `PodRunner`, `Report`; the in-game window (`bench.ui`) |

Forge's rules are not modified. `scripts/setup.sh` applies five small patches from `patches/forge/`; only 0004 changes AI decisions, and it has an off switch:
- **0001, deck importer.** Before: a `// Category` heading after `// Commander` (as in Moxfield/Archidekt exports) was skipped as a comment, so the following legendary creatures stayed in the Commander section. After: such a heading starts the main deck.
- **0002, home-screen button.** A "Commander Bench" button that opens the bench window inside Forge's desktop game, shown only when the bench classes are on the classpath.
- **0003, per-game state.** See "Games side by side" below.
- **0004, AI plays hard cards.** See "Cards the AI dropped" below.
- **0005, faster rules checks.** Same answers, less work. See "Second profile: the slowest games" below.

Forge is built from source by `scripts/setup.sh` and used as a jar. `scripts/forge.sh` starts Forge's desktop game with `-Dsentry.enabled=false`, which switches off its crash reporter entirely.

## Run the proof

```bash
scripts/setup.sh
```

```bash
scripts/run.sh proof
```

Output on this machine (4 vCPU, Java 21):

```
[1] Forge 2.0.17-SNAPSHOT-12.02 started headless in 7419 ms; card scripts for 33960 distinct cards.
[2] Decklist: commander [Rosheen Meanderer], 99 main cards resolved; unsupported: [line 9 'Definitely Not A Real Card' (no Forge rules script for this card name)]
[3] Seeded game (seed 42) vs 3 passive opponents: completed in 3905 ms; opening hand [Forest, Mountain, Forest, Forest, Mountain, Mountain, Mountain]
    end of pilot turn 1: damage 0.0, usable mana 1.0, board power 0.0
    end of pilot turn 3: damage 0.0, usable mana 3.0, board power 0.0
    end of pilot turn 5: damage 4.0, usable mana 5.0, board power 4.0
    play log excerpt: ...
[4] Re-ran seed 42: identical log and metrics
```

## Cards the AI dropped

Forge tags 2,423 card scripts `AI:RemoveDeck:All`, meaning "the AI may play this poorly". `AiController` filters out every play of such a card unless the Flat Monte Carlo search is active. That search is on in Forge's desktop games, but its budget is wall-clock time, so the bench keeps it off for reproducibility. The result was that these cards were dead for **every** seat: the deck under test and the precon opponents alike.

What we saw with the Ghave list (`decks/ghave-saprolings.txt`):
- Across 189 pilot turns, the AI never cast Ghave, Guru of Spores (its commander), Saproling Burst, Nemata or Beast Within.
- It never activated Phyrexian Tower's sacrifice ability.

Patch 0004 has two parts:
- **Plays the flagged cards.** `Game.AI_PLAY_FLAGGED_CARDS` lets the heuristic AI play these cards. The bench turns it on by default, with a checkbox and config field `aiPlaysFlaggedCards` to turn it off.
- **Fixes counter-removal costs.** `ComputerUtilCost.checkRemoveCounterCost` refused any "remove a +1/+1 counter from a creature you control" cost on a creature other than the source, so Ghave could never activate. Now `AiCostDecision` picks the creature with the most counters that survives losing one (or has undying). It never kills a creature to pay.

Same 24 seeds, 4-player pods, Ghave deck against 3 precons, with only that switch changed:

| | Stock (`aiPlaysFlaggedCards: false`) | Patched |
|---|---|---|
| Ghave cast | 0 | 27 |
| Ghave activations | 0 | 100 |
| Saproling Burst cast / activated | 0 / 0 | 4 / 7 |
| Beast Within cast | 0 | 9 |
| Nemata activations | 0 | 3 |
| Phyrexian Tower sacrifice | 0 | 0 |
| Pilot wins (games decided) | 4 of 21 | 7 of 21 |

The patched run was cut off after 22 of its 24 games, so it is missing seeds 17 and 21. In the stock run those two seeds hit the wall-clock limit, so both runs have the same 21 decided seeds. Each run also had one more timeout, on seed 3, which counts as undecided.

The win counts come from 21 games each. 5 seeds were won only by the patched AI and 2 only by the stock AI, which is not statistically significant (two-sided sign test p ≈ 0.45). The clear change is that the deck's key cards are now played. In a game we checked, Ghave entered with 10 counters (doubled), made 9 Saprolings, and stayed alive at 1/1.

Precon opponents get the same change, so tournament and pod results are comparable across decks.

Still not handled: Forge's mana payment never chooses sacrifice-as-cost mana abilities (Phyrexian Tower), and cards tagged because their AI logic is missing can still be misplayed. The per-card use counts in **Test vs precons → Hard-for-AI cards** show what was actually played.

## Where the time goes (profiled)

Measured by replaying three recorded tournament games (same seeds, 4-player Commander, Forge AI in every seat) with Java Flight Recorder and timers around each AI decision:

- **AI decisions are at least 55% of game time** (48 s of 88 s in two replayed games). The largest single share is the AI's own main phases (12 s, where most plays happen). About 20 s goes to decisions on *other* players' turns that end with the AI passing priority (upkeep, draw, combat steps, end step). Inside a decision, most of the time is spent predicting combat (`ComputerUtilCombat`, `AiBlockController`) and checking playability, which walks every static and replacement effect on the battlefield.
- **The rest is the rules engine**: static-ability layers, state-based actions and trigger checks, which scan all cards in play. This is why token-heavy boards slow down sharply.
- **Garbage collection is small** (1.7% of wall time in pauses). Switching from G1 to the Parallel collector still made the same games **about 6% faster** (110.8 s → 104.3 s for the three replays), with byte-identical game logs. `scripts/run.sh` and `scripts/forge.sh` now use it. To change it, set `JAVA_OPTS` (command line) or `FORGE_JAVA_OPTS` (Forge).

Tried and rejected:

| Change | Result |
|---|---|
| Forge's "performance mode" | Faster, but it skips a rules step: when checking whether a player can cast another player's card, it doesn't first make a copy of the card under that player's control, so some of those checks can come out wrong. Not used. |
| Fast path for counter-related replacement checks | No measurable gain (within run-to-run noise). Reverted. |
| Caching combat predictions across decisions | Measured, not built: see "Caching across decisions" below. Note that changing which random numbers the AI draws doesn't break reproducibility: the same seed still gives the same game. It only means games recorded before the change play out differently and have to be re-run. |
| Skipping AI evaluation on opponents' turns | Not done. Those decisions occasionally do play something (instant-speed removal, flash), so skipping them would weaken the AI. |

## Second profile: the slowest games

The first profile used typical games. This one replayed the 24 slowest games of the recorded tournament (including the four that hit the 600 s limit), with Java Flight Recorder and per-decision timers. Most of their time went to four checks that the AI runs many times per decision, each doing far more work than its answer needs. Patch 0005 changes those four places:

| Where the time went | Change in 0005 | Same games? |
|---|---|---|
| `CardProperty.cardHasProperty`, which tests a property such as `Creature.YouCtrl+powerGE3` against a card, is a chain of 266 `if/else if` string comparisons. A property near the end compared up to 265 strings first. | The first branch that can match a property string is computed once and cached; the chain then starts there. The generator `patches/forge/tools/cardproperty_dispatch.py` rebuilds the patched file from Forge's own, so the conditions stay exactly as written. | Yes, byte-identical logs |
| "Can this creature block that one?" Flying, shadow and landwalk are each a static ability on the attacker that applies only to itself (`ValidAttacker$ Creature.Self`). Every blocking check walked every static ability of every card in play. | The attacker's and blocker's own abilities are checked first, and another card's ability that only applies to its own card is skipped without evaluating it. | Yes, byte-identical logs |
| Listing a card's plays copies the card and recomputes every static ability in the game twice for each alternate way to play it (adventure, face-down card, modal double-faced card). This also ran for modal double-faced lands already on the battlefield. | A card on the battlefield gets no alternate ways to be played, as was already the case for spells. | Same plays; see below |
| The same copying ran for every card in an opponent's graveyard, exile or library, on every priority, although the AI can't play those cards without a permission (Gonti, Hostage Taker). | Those cards are skipped unless the AI has such a permission. | Same plays; see below |

**Measured** on the same machine, 4 games at once, replaying 24 slow games with and without patch 0005:

| | Without 0005 | With 0005 |
|---|---:|---:|
| 20 games that ended the same way both times | 2,606 s | 1,684 s (**35% less**) |
| Slowest of them (seed 63) | 526 s | 279 s |
| Seed 75 (timed out in the tournament) | timed out at 600 s | won on turn 60 after 204 s |
| Seeds 112 and 10001004 | timed out at 600 s | still timed out at 600 s |

The first two changes give byte-identical game logs. The last two skip copies that could never produce a play, but each copy took game timestamps, which Forge uses to order effects that apply at the same time. With fewer timestamps taken, later timestamps have different numbers, so a game can take a different path from the same seed. In the replays above, every game that ended with a winner in the tournament had the same winner on the same turn, but games recorded before 0005 can't be replayed exactly with it. The tournament results were re-run with it.

Also tried and reverted: walking the static-ability zones without copying them into one list first. `Player.getCardsIn` already copies each zone, so this only swapped the final copy for iterator overhead, and the games ran 14–39% slower.

### Caching across decisions

The idea: remember the AI's evaluation of a board and reuse it until the board or the known information changes. Measured on the same slow games by fingerprinting the game state at every AI decision:

- **No decision repeated an exact earlier state.** Something always changes between two decisions: the phase, the stack, a tapped card, a life total.
- **Ignoring the phase, about a third of decisions repeated an earlier state**, but about 8% of those then made a different choice. The phase or step changes what is legal and what the AI wants.
- **The one cost worth caching** is the AI's board evaluation, which predicts the next combat for each removal target. A cache keyed on the board would have saved 8–19% of that time. Some cache hits returned a different value than a fresh evaluation, because Forge's blocking prediction draws random numbers: the cached value is not always the value the AI would have computed.

So a cache would save little and would weaken or change decisions. Making the checks themselves cheaper (patch 0005) saved more and left the games the same.

A side finding from these replays: a game that runs right after a timed-out game, in the same program, can differ slightly (one replay listed two attackers in a different order). The likely cause: the stopped game's thread can keep running for a moment, and some of Forge's AI searches have time budgets, so what they find depends on speed. This is one more reason the tournament no longer relies on a time limit (see the README's tournament section).

The reliable speedup is parallelism: tournaments and pods run one game per thread, and results are identical whatever the thread count (covered by a test). On 4 cores use `--threads 4`.

## Third round: indexes and caches (patch 0006)

A profile of the slowest games after patch 0005 showed three costs that grow with the board rather than with what matters to the answer:

- **Static-ability queries** ("does anything stop this creature from attacking?", "does anything change who can block?") walk every static ability of every card in play and skip all but the few with the mode asked about. Most modes never occur in a game: no card in the tournament has an ability that makes a creature assign combat damage by its toughness, yet that question was asked for every creature in every combat prediction.
- **Replacement-effect lookups** visit every card in the game for every event (a card moving, damage, a counter), although most event types are replaced by no card in play.
- **The AI's gang-block search** (`AiBlockController.makeGangBlocks`, 58% of the samples in the slowest game) tries every pair of possible blockers against each attacker and, for each pair, recomputed the same per-blocker values: the blocker's value, the damage it deals, the damage it can absorb.

Patch 0006 changes three things:

| Change | How | Same games? |
|---|---|---|
| Index of static-ability modes and replacement event types | The game records every mode and event type any of its cards' abilities has ever had (when an ability is created, copied or moved to another card; the replacement effects Forge creates on demand, such as shield counters, are always treated as present). A static-ability query for a mode the game has never seen, and a replacement lookup for an event type no card replaces, return at once. 65 query loops are rewritten by `patches/forge/tools/static_mode_sources.py`, which only rewrites a loop whose first statement skips every ability without the mode, and lists the 7 it leaves alone. | Yes, byte-identical logs |
| Per-blocker values in the gang-block search | Computed once per attacker instead of once per pair of blockers. | Yes, byte-identical logs |
| AI attack order | `AiAttackController` ran its checks for creatures that must attack on a thread pool, so the order of attackers depended on thread timing. They now run in order on the game's thread. | Removes a source of different games (below) |

**Measured** with the speed suite (22 games), four programs at once on the 4-core machine, one game at a time each: two copies of the build with 0005 and two with 0006, so each comparison has a same-build control.

| | 0005 (two runs) | 0006 (two runs) |
|---|---:|---:|
| All 22 games | 2,432 s / 2,484 s | 1,525 s / 1,531 s (**37–38% less**) |
| Pathological group (4 games): median, worst | 294 s, 539 s | 121–125 s, 200–206 s |
| Expensive group (8 games): median, worst | 102 s, 154 s | 88 s, 124 s |
| Ordinary group (10 games): median | 22 s | 19–20 s |
| Same-build control | +2.2% between the two 0005 runs | +0.4% between the two 0006 runs |

All 22 games played exactly the same with 0006 as with 0005, except game 62 in one of the 0005 runs, which is the attack-order problem: the same 0005 build has played that game three different ways in five runs, and 0006 played it the same way every time. The largest gain is on the largest board: the slowest game (seed 173, a token board) went from 494–539 s to 107–108 s.

Measured one change at a time against 0005 (same setup, one run each): the index alone saved 20% and gave byte-identical logs; the attack-order change cost nothing measurable (+1.5%, inside the noise of the control). The gang-block cache was measured alone only in its first version, described next (19% less).

Tried and changed before it went in: the first version of the gang-block cache also computed "can the attacker get first strike?" once per attacker. That changed two of the 22 games. Switching each cached value on separately (a debug build, one game) showed why: the question can ask whether an ability's cost could be paid, and Forge's cost check takes game ids. Asking it fewer times shifted the ids of everything created later, and with them the order of some choices. It is asked as often as before, and only values whose computation has no side effects are cached.

## Scaling with board size

`scripts/run.sh scale` builds boards of 10 to 1,000 permanents and times the rules engine's and the AI's common operations on each. Every board has the same 8 rules-relevant cards (two anthems, Ghostly Prison, Propaganda, Doubling Season, Soul Warden, a flyer, a deathtouch creature); the rest are Grizzly Bears and Forests split over four players, which interact with nothing. An operation whose time grows with the number of permanents is therefore doing work for cards that can't affect its answer. Measured on the 0006 build ([`research/results/scale-0006`](results/scale-0006/scale.txt); part of that run shared the machine with a benchmark, so its times are approximate) and on the 0007 build ([`research/results/scale-0007`](results/scale-0007/scale.txt), run alone):

| Operation | 508 permanents: 0006 → 0007 | 1,008 permanents: 0006 → 0007 | Growth k (time ~ N^k): 0006 → 0007 |
|---|---:|---:|---:|
| AI chooses attackers | 506 s → 236 s | not run | 3.8 → 3.5 |
| AI predicts the blocks against 10 attackers | 3.0 s → 1.2 s | 20.6 s → 13.8 s | 2.4 → 2.3 |
| Recompute static abilities (layers) | 517 µs → 722 µs | 2.4 ms → 2.1 ms | 1.6 → 1.5 |
| State-based actions | 919 µs → 1,624 µs | 2.5 ms → 2.2 ms | 1.4 → 1.3 |
| Value of one creature | 120 µs → 2.5 µs | 310 µs → 2.5 µs | 1.5 → constant |
| Can one creature block another? | 39 µs → 15 µs | 96 µs → 24 µs | 1.1 → 0.8 |
| Can one creature attack? | 0.1 µs → 0.2 µs | 0.2 µs → 0.1 µs | constant |

- **Choosing attackers is the extreme case.** For each creature it might attack with, strongest first, the AI predicts the opponents' whole next combat again with that creature tapped (`AiAttackController.notNeededAsBlockers`). That is N block predictions, each about N^2.3. Making this loop itself cheaper (for example, stopping early) would change the AI's decisions and is not done.
- **Questions about one card should not depend on the board.** On 0006, valuing a creature and "can this creature block that one?" both grew with it, because each asked whether any card in play has a rule that changes the answer. Patch 0007 made valuing a creature constant (2.5 µs on any board). The blocking check still grows a little, because it still asks for every card whether a static ability forbids the block. These questions run inside every block prediction, so the two AI lines fell with them, without any change to what the AI decides.
- Patch 0007 does not touch layers or state-based actions. Their times moved in both directions between the two runs, which is the run-to-run spread of single-board timings. Recomputing them over all cards is inherently at least linear; the growth above linear is the next thing to look at.

## Fourth round: rules no card has (patch 0007)

The profile of the 0006 build still showed scans whose answer could be known in advance:

- Replacement lookups for damage, destroy and untap events were always made, because Forge creates the replacement effects of shield and stun counters only when a card's effects are listed, so the index of patch 0006 could not know whether one existed. `Card.canUntap` alone was 8.6% of the slowest games' time.
- Ten more static-ability loops have the shape the generator already rewrites, except that they copy the card list and add the card asked about first.
- "Can this creature block that one?" scanned every card for a "can't be blocked except by" ability that applies to other creatures. Flying, shadow, landwalk and their kind apply only to their own creature, and in most games no card has any other kind. This check runs inside valuing a creature, so valuing one creature grew with the board.
- `GameEntity.staticDamagePrevention` scanned every card in play for each damage event, even when no card could prevent damage.

| Change | How | Measured (speed suite, 22 games) |
|---|---|---|
| Counter-noted replacement events | When a shield counter is first put on a card, the game notes damage and destroy events; when a stun counter is, untap events. Until then those lookups return at once. | Together with the next row: 14.2% / 14.5% less time than 0006 (two runs each; controls +0.0%, +0.4%); all games identical |
| 10 copied-list loops | `static_mode_sources.py` now also rewrites a loop over a copy of the card list when the copy is used for nothing else (it checks the list is not read after the loop and that only `add` calls come between the copy and the loop) | (with the row above) |
| Self-only blocking restrictions | The game notes whether any card has ever had a "can't be blocked except by" ability that applies to other creatures. Without one, the check stops after looking at the attacker and the blocker. | Neutral on the suite (−0.3% / +0.8%; control −1.2%); all games identical. Valuing one creature on a 1,008-permanent board: 55 µs → 2.6 µs |
| Damage-prevention scan | Skipped when the game has no damage replacement effect | AI block prediction against 10 attackers on 1,008 permanents: 9.9 s → 7.7 s |

**Measured together** (same setup as 0006: two copies of each build at once, one game at a time each):

| | 0006 (two runs) | 0007 (two runs) |
|---|---:|---:|
| All 22 games | 1,556 s / 1,539 s | 1,274 s / 1,280 s (**17–18% less**) |
| Pathological group (4 games): median, worst | 137–139 s, 206–208 s | 88–92 s, 139–141 s |
| Expensive group (8 games): median, p90 | 90–94 s, 131–132 s | 74 s, 113–116 s |
| Ordinary group (10 games), run on their own | 329 s / 325 s | 301 s / 304 s (6–8% less) |
| Same-build control | −1.1% between the two 0006 runs | +0.5% between the two 0007 runs |

Every game played byte-identically in all four runs. In the full-suite run the ordinary group looked 7% slower with 0007 (median 17.3 s → 18.3–18.7 s). Those games come last in the suite, and the 0007 programs reached them while the slower 0006 programs were still playing heavy games, so they shared the machine with more work. Run on their own (the table's ordinary row), they were 6–8% faster, and identical.

One risk is not ruled out by these 22 games. Forge creates a counter's replacement effects when it first lists that card's effects, and creating one takes a game id. Skipping a lookup that would have listed them can move that creation later, which shifts the ids of what is created after it and can change later choices, as the first gang-block cache did. Placing the counter notes its events, so the lookups that matter still happen. A shift can only come from a skipped lookup of another event type, made between the counter being placed and the next lookup that visits the card. Zone changes visit every card, and they are never skipped. No game in the suite differed.

## Fifth round: cached trigger lists (patch 0008)

Combat prediction asks, for every attacker and blocker pair it considers, which triggers on the battlefield could pump either creature. To answer, it collects every trigger of every card in play, and each card built its trigger list anew on every call: a copy of its own triggers plus those granted by keywords and other cards' effects. On a 1,008-permanent board this was about a third of the AI's block prediction.

Patch 0008 caches each card's trigger list the way patch 0005 already caches its static abilities. The two lists are built from the same inputs (the card's own list, its split halves, the trait-change tables, its keywords, and whether its abilities have been removed). The cached list is reused only while every one of those inputs is unchanged, checked on every read, so no caller has to invalidate anything.

Measured against 0007 (two copies of each build at once, as before): 1,299 s → 1,260 s and 1,299 s → 1,252 s (**3.0–3.7% less**), with same-build controls of 0.0% and −0.6%. All 22 games were identical in every run. The AI's block prediction against 10 attackers on 1,008 permanents went from 8.6 s to 7.4 s.

This was also the first comparison the quick suite ([`bench/speed-suite-quick.json`](../bench/speed-suite-quick.json)) was not chosen to fit. Its five games predicted 0.976 and 0.964 where the full suite measured 0.970 and 0.963. Its same-build control, though, drifted 2.5% (the full suite's: 0.0%), so the quick suite reliably flags a change of a few percent but cannot measure it.

## Sixth round: a method the JIT never compiled, and a cache that can't be exact

A profile of the 0008 build (the quick suite, 5 games) put 19% of all samples in the body of one method, `CardProperty.cardHasProperty`. That method answers every "is this card a creature you control?"-style question. The time was not in any particular branch, and the cause is the JVM, not the code: the method is 16,233 bytes of bytecode, and HotSpot by default never JIT-compiles a method over 8,000 bytes (`DontCompileHugeMethods`). So it ran in the bytecode interpreter for the whole of every game. `AbilityUtils.xCount` (10,696 bytes, computing card-defined amounts such as "the number of creatures you control") had the same problem. Scanning every Forge class found two more methods over the limit, both used only when cards are created.

The launch scripts now pass `-XX:-DontCompileHugeMethods`, after any options set in `JAVA_OPTS` or `FORGE_JAVA_OPTS`, so a custom heap size keeps it. Compilation doesn't change what the code does, and every game played the same:

| | Without the flag | With the flag |
|---|---:|---:|
| All 22 games (one run each, two games at a time each) | 1,164 s | 989 s (**15% less**); wall time 584 s → 496 s |
| Pathological group: median, worst | 80 s, 141 s | 67 s, 131 s |
| Expensive group: median, worst | 70 s, 120 s | 53 s, 83 s |
| Ordinary group run on its own (two runs each) | 258 s / 260 s | 249 s / 248 s (4–5% less; controls +0.6%, −0.3%) |

In the mixed run the ordinary group looked 8% slower. As with 0007, those games run last, and the faster program reached them while the other was still playing heavy games. Run on their own they were faster. A few individual games are slower, by up to about 20%, typically the first game in a JVM, which pays for compiling the large method.

**Tried and rejected: reusing board evaluations across decisions.** About 40% of game time is spent scoring board positions (`ComputerUtil.evaluateBoardPosition`), which predicts the opponent's next combat. Forge caches the score within one decision and clears it whenever the AI next chooses a spell. Reusing it while the board is unchanged would only be exact if the computation were a pure function of the board. A debug build counted, on the quick suite, every evaluation, whether it drew random numbers or took game ids, and whether the same board state (a fingerprint of life totals, zone sizes, and every permanent's power, toughness, damage, counters, keywords and status) had been scored before:

- 7,768 evaluations took 163 s of the 410 s played.
- 6,663 of them, 163 s of the 163, drew random numbers: the block prediction decides some blocks by chance. Reusing such a result skips those draws and changes every later random choice in the game. Only 4 evaluations took ids.
- Even ignoring that, only 241 evaluations (22 s, 5% of game time) scored a board state already seen in the same game.

So the cache could save at most about 5%, by changing games, which would then need a statistical check of AI strength. It was not built.

## Seventh round: attack selection (patch 0009)

Choosing attackers was the steepest cost on large boards (time ~ N^3.6). For each creature it might attack with, `AiAttackController.notNeededAsBlockers` predicts every opponent's next attack again, with that creature unavailable as a blocker. Each prediction asks, for every attacker and blocker pair, "can this blocker destroy that attacker?" and the reverse, and on 0008 each answer scanned the battlefield several times. Profiled on a 258-permanent board, those two questions were 70% of the time. Patch 0009 makes four changes, each exact:

| Change | How |
|---|---|
| Reuse pairwise answers across the hypothetical combats | Inside one `notNeededAsBlockers` call the board doesn't change, so `CombatMemo` keeps the two answers, keyed by the creatures, the flags, which creatures attack whom, and the attackers the blocker already blocks. An answer is kept only if computing it drew no random number and took no game id or timestamp, so skipping a recomputation skips nothing the game would notice. Answers that did take ids, from a cost check or a copy of a transforming creature, are recomputed as before. A verify mode (`-Dforge.combatMemo.verify=true`) recomputes every reused answer and compares: 0 mismatches in 23,190 reuses on the quick suite and 97,131 on the board benchmark. |
| "Can this creature gain a keyword?" | It scanned every ability of every permanent its controller had, for each pair, to find an activated pump that grants keywords. The game now notes when such an ability is first created, copied, moved or given its keyword parameter, and the question returns at once in a game that never had one. |
| Combat triggers | Six combat-prediction functions collected every trigger of every card in play into a set, then skipped all but six trigger modes. Only triggers of those modes are collected now, in the same order. |
| Damage-changing cards | `Card.staticReplaceDamage` compares each card in play against a list of twelve card names; one hash lookup now replaces up to twelve string comparisons. |

One caveat, as with 0007: listing a land's abilities for the first time creates its basic mana ability, which takes an id, so a skipped scan can only matter if it would have been the first listing. Lands' abilities are listed at nearly every priority pass, long before combat prediction.

**Measured** on the board-size benchmark (one run each; the 0008 and 0009 numbers come from two separate paired runs, so they are approximate), and on the quick suite:

| | 0008 | 0009 |
|---|---:|---:|
| AI chooses attackers, 258 permanents | 13.3 s | 4.3 s |
| AI chooses attackers, 508 permanents | 160 s | 34 s |
| Growth of choosing attackers (time ~ N^k, 108–508 permanents) | k = 3.6 | k = 3.0 |
| AI predicts blocks against 10 attackers, 508 permanents | 1.0 s | 0.72 s |
| Quick suite (5 games): total, identical games | 352 s | 337 s (4% less), 5 of 5 identical |

Real games gain less than large boards, because choosing attackers is a smaller share of their time. The full 22-game suite was run once over this and the next three patches together; see [Full-suite check of patches 0009–0012](#full-suite-check-of-patches-00090012).

## Eighth round: combat triggers and first strike (patch 0010)

Profiled on 0009 with a 258-permanent board, choosing attackers still spent much of its time collecting combat triggers (ten loops over every card on the battlefield and in the command zone, once per prediction) and asking whether each attacker deals first-strike damage (once per possible blocker, while forming gang blocks). Patch 0010 makes four changes, each exact:

| Change | How |
|---|---|
| Combat triggers, once per attack decision | Inside `notNeededAsBlockers` the board doesn't change, so `CombatMemo` collects the combat-mode triggers of each zone once and reuses the list. Callers receive them in the same order as before. |
| "Does this creature deal first-strike damage?" | Kept in `CombatMemo` the same way as the pairwise answers: keyed by the creature, the flag and which creatures attack whom, and kept only if computing it drew no random number and took no id. |
| Player damage-changing cards | `Player.staticReplaceDamage` compared every card in play against sixteen card names; one hash lookup now passes over cards that aren't any of them. |
| Blocking alone | `CombatUtil.canBlock` counted its controller's creatures for every creature, though the count matters only for creatures that can't block alone. It now checks that first. |

Verify mode recomputed every reused answer: 0 mismatches in 846,126 reuses on the quick suite and 2,244,257 on the board benchmark.

**Measured** on the board-size benchmark (paired runs: 0009 against the first two changes, then those against all four), and on the quick suite:

| | 0009 | 0010 |
|---|---:|---:|
| AI chooses attackers, 258 permanents | 3.6 s | 2.4 s |
| AI chooses attackers, 508 permanents | 34 s | 21 s |
| Growth of choosing attackers (time ~ N^k, 108–508 permanents) | k = 3.1 | k = 3.1 |
| Quick suite (5 games), identical games | | 5 of 5 identical, time within noise (−1.3% and +0.2% for the two halves) |

This round cut a constant factor, not the growth rate. Most of the remaining time is in deciding which creatures can block which attackers (`CombatUtil.canBlock`, and inside it the check for attackers that must be blocked), which the next round targets.

## Ninth round: one pass for lure keywords (patch 0011)

After 0010, the largest remaining cost of choosing attackers was deciding which creatures can block which attackers. For every attacker and blocker pair, `CombatUtil.canBlock` asks whether the blocker must instead block some other attacker with a lure effect ("must be blocked if able", "all creatures able to block it do so", MustBeBlockedBy...). That check visits every attacker, and for each it searched the attacker's keywords five separate times, once per lure wording. Patch 0011 first makes one pass over the attacker's keywords, hidden or not, for anything that starts like a lure keyword. Only when one is found do the original checks run. The prefixes cover every wording the checks test, so the result is the same: exact by construction, and the quick suite played identically.

| | 0010 | 0011 |
|---|---:|---:|
| AI chooses attackers, 258 permanents | 2.6 s | 2.0 s |
| AI chooses attackers, 508 permanents | 23.1 s | 15.3 s |
| Growth of choosing attackers (time ~ N^k, 108–508 permanents) | k = 3.2 | k = 2.95 |
| Quick suite (5 games), identical games | 312 s | 304 s (2.5% less), 5 of 5 identical |

(Paired runs, one each. The 0010 numbers differ slightly from the previous round's because these runs were made at another time.)

## Tenth round: two more answers kept while choosing attackers (patch 0012)

Profiled on 0011 with deeper stacks (JFR keeps 64 frames by default, which hid the outer callers): 83% of choosing attackers is inside `notNeededAsBlockers`, almost all of it predicting the opponents' blocks. Two questions there scanned a whole board and were asked many times on the same board:

| Change | How |
|---|---|
| "How many useful creatures does this player have?" | `ComputerUtil.countUsefulCreatures` checks every creature the player controls (listing its abilities). The block AI asks once for each attacker and possible blocker pair while deciding whether to trade. It is now kept in `CombatMemo`, keyed by the player. |
| An attacker's power bonus with no blocker | `predictPowerBonusOfAttacker(attacker, null, ...)` collects every pump and trigger on the battlefield. The danger checks ask it for every attacker in every prediction. It is now kept, keyed by the attacker, the flags and which creatures attack whom: with no blocker, that is all it reads from the combat (the one passed, or else the game's own). |

Both use the same rule as before: an answer is kept only if computing it drew no random number and took no id or timestamp. Verify mode: 0 mismatches in 892,575 reuses on the quick suite and 2,329,149 on the board benchmark; the quick suite played identically.

**Measured** in two runs of each build, one after the other (choosing attackers, by board size):

| permanents | 33 | 58 | 108 | 258 | 508 |
|---|---:|---:|---:|---:|---:|
| 0011 | 8.2 / 7.5 ms | 32 / 24 ms | 123 / 115 ms | 2.02 / 1.84 s | 14.2 / 13.2 s |
| 0012 | 7.2 / 6.9 ms | 23 / 21 ms | 112 / 117 ms | 1.37 / 1.55 s | 10.5 / 12.1 s |

Quick suite: identical games, total 311 s → 315 s (+1.4%, within the suite's run-to-run noise of about 2.5%). Real games are mostly small boards, where these questions are cheap.

## Full-suite check of patches 0009–0012

Patches 0009–0012 were each accepted on the 5-game quick suite and the board benchmark. All four were then checked together on the full 22-game suite: 0008 (with the JIT flag) against 0012, run at the same time, two games at once each. For the 0008 side, the 0008 versions of the twelve files these patches change were compiled and put ahead of the jar.

| | 0008 | 0012 |
|---|---:|---:|
| Identical game logs | | 22 of 22 |
| Expensive games (8), total | 446 s | 380 s (−15%) |
| Pathological games (4), total | 363 s | 317 s (−13%) |
| Ordinary games (10), total, run alone | 239 s | 234 s (−2%) |
| All 22 games, total | 928 s | 844 s (−9%) |

In the mixed run the ordinary games came out 24% slower (118 s → 147 s). That is the end-of-suite artifact seen before: the short ordinary games run last, and whether they overlap a long game depends on scheduling. Run on their own (`--only ordinary`), they were 2% faster and identical.

## Board composition (scale benchmark `--board`)

The board benchmark so far filled boards with one vanilla creature (Grizzly Bears). `scripts/run.sh scale --board B` now chooses the filler creatures, to separate the cost of creature count from tokens and ability density:

| board | filler creatures |
|---|---|
| `bears` (default) | Grizzly Bears |
| `tokens` | 1/1 Soldier tokens |
| `mixed` | twelve common creatures with keywords, mana and tap abilities, firebreathing |
| `pumps` | Pestilent Wolf ({2}{G}: gains deathtouch), an activated keyword pump |
| `triggers` | Blood-Chin Rager, an attack trigger |
| `lure` | Prized Unicorn and Mortipede (lure as a keyword, and as a pump that grants it hidden) |

The benchmark also now makes the AI's combat the game's combat, as in a real game: Forge's mana AI reads the game's combat during the declare-attackers step, and the mixed board (with mana creatures) crashed without one. Choosing attackers on 0012 (one run each; two boards at a time):

| board | 108 | 258 | 508 permanents | growth k |
|---|---:|---:|---:|---:|
| bears | 0.26 s | 1.7 s | 11.4 s | 2.4 |
| tokens | 0.25 s | 2.0 s | 13.9 s | 2.6 |
| mixed | 0.37 s | 2.1 s | 35.2 s | 2.9 |
| triggers | 0.38 s | 1.6 s | 14.3 s | 2.3 |
| lure | 0.59 s | 1.0 s | 13.7 s | 2.0 |
| pumps | 3.5 s | 122 s | (over the 30 s limit) | 4.1 |

Tokens behave like vanilla creatures. The outlier is a board of keyword pumps: the "could this creature gain first strike, deathtouch ...?" check finds a pump ability on every creature and asks whether its cost can be paid, and the next round shows why that defeated the reuse.

## Eleventh round: rolls that can't change the answer (patch 0013)

On the pump board, 70% of choosing attackers was in `ComputerUtilCost.canPayCost`, and the reuse of 0009 kept almost none of the answers (18,715 impure). Each cost check drew random numbers. For every mana source, the mana AI rolls whether the source is held back for a spell planned for the second main phase (`RESERVE_MANA_FOR_MAIN2_CHANCE`), and it rolls before it checks whether any spell is planned. The roll only matters in main phase 2 or cleanup, or for a source actually held for such a spell. Otherwise the answer is "not reserved" whatever is rolled.

Patch 0013 has the mana AI report rolls of that kind (same roll, same order, same random stream as before). `CombatMemo` keeps an answer when the only random numbers drawn computing it were such rolls, and records how many. When it reuses the answer it makes the same number of rolls again (one `nextInt(100)` each). Recomputing on the same board would make the same rolls on the same path, so the random stream ends where it would have, and the answer can't differ. An answer that drew any other random number, or one of these rolls where it mattered, is still computed every time. In verify mode, a reused answer is recomputed rather than replayed, which keeps the stream as it would be without the memo.

Verify mode: 0 impure answers left and 0 mismatches (892,672 reuses on the quick suite, 422,115 on the pump board). The quick suite played identically with the replay on.

| choosing attackers, pump board | 58 | 108 | 258 permanents | growth k |
|---|---:|---:|---:|---:|
| 0012 | 0.64 s | 3.2 s | 106 s | 4.0 |
| 0013 | 0.25 s | 0.79 s | 10.8 s | 3.0 |

Quick suite: identical games, total 314 s both ways (+0.2%).

## Twelfth round: damage-prevention sources listed once (patch 0014)

On the mixed board, a quarter of choosing attackers was in `GameEntity.staticDamagePrevention`. Each damage prediction walked every card in the battlefield, graveyards, exile, command zone and stack and listed its replacement effects, looking for one that prevents damage. The presence index of 0006/0007 can't skip this in real games: with 100-card decks some card almost always has a damage replacement effect. Listing a card's effects is cached, but checking the cache is still work for each card on each call.

Patch 0014 gives `Game` a value cache for stretches in which the AI only predicts on the board (`beginUnchangedBoard` / `unchangedBoardValue`). `CombatMemo.scope` opens one. Within it, the cards that have a damage-preventing replacement effect are listed once, and each prediction runs the original checks over just those cards, in the same order. Outside such a stretch nothing changes. Verify mode compares the cached list with a fresh one on every use: 0 mismatches on the quick suite and the mixed board. The quick suite played identically.

| choosing attackers | 108 | 258 | 508 permanents |
|---|---:|---:|---:|
| mixed board, 0013 | 137 ms | 1.74 s | 26.3 s |
| mixed board, 0014 | 110 ms | 1.28 s | 20.7 s |
| bears board, 0013 | 108 ms | 1.13 s | 7.8 s |
| bears board, 0014 | 102 ms | 1.11 s | 8.2 s |

(one run each, one after the other; bears is unchanged within noise.) Quick suite: identical games, +0.2%.

## Thirteenth round: replacement checks visit only cards that could replace (patch 0015)

After 0014, the next scan was `ReplacementHandler.getReplacementList`, reached from `ComputerUtilCombat.isCombatDamagePrevented` for each predicted attacker. It visits every card in the game, libraries and hands included, and lists each card's replacement effects. For any event other than a zone change (Moved), the first test that can differ between effects is a test of the effect's mode, and the tests before it have no side effects. So a card with no effect of the event's mode adds nothing and changes nothing.

Patch 0015 uses the unchanged-board stretch of 0014. Within it, the cards that have an effect of the event's mode are listed once per event type (in the order the full visit uses), and only those are visited, with the original checks. Zone-change events, and everything outside the stretch, take the full visit as before. Verify mode: 0 mismatches on the quick suite and the mixed board. The quick suite played identically (time −0.5%).

| choosing attackers, mixed board | 258 permanents | 508 permanents |
|---|---:|---:|
| 0014 | 1.59 s / 1.46 s | 20.8 s / 21.1 s |
| 0015 | 1.38 s / 1.27 s | 17.2 s / 16.9 s |

(258: two pairs of runs of 15 s each, medians of 10–12 runs. Shorter runs of 1 s had shown 0015 6% slower at this size, which the longer runs did not confirm. Bears board: 9.2 / 8.8 s against 10.3 / 8.8 s, no difference beyond noise.)

## Fourteenth round: "is my life in danger?" kept, with its roll replayed (patch 0016)

`ComputerUtilCombat.lifeInDanger` was about a fifth of choosing attackers on the mixed board. The block AI asks it again and again while it tries blocks. Every call rolls `nextInt(80)` for a bonus to the danger threshold, and the roll is used only when the AI profile's maximum threshold is above its minimum. In the Default profile (used by the benchmarks and the tournaments), and in Hard and Hardest, the two are equal, so the roll never changes the answer.

Patch 0016 keeps `lifeInDanger` answers in `CombatMemo` and reports that roll as harmless. The memo's replay now records each harmless roll's bound (so it can replay `nextInt(80)` as well as the mana AI's `nextInt(100)`), in order. With a profile where the roll matters, the answer still counts as impure and is recomputed every time. The answer reads the whole combat, blocks included, and blocks change while the AI assigns them, so its key is a full signature taken on every call: attackers, defenders, bands, blocked status, and each attacker's blockers in order.

Verify mode: 0 mismatches and 0 impure answers on the quick suite and the mixed board; the quick suite played identically (time −1.1%). Fewer of these answers are reused than of the pairwise ones, since the blocks differ between most calls.

| choosing attackers, mixed board | 258 permanents | 508 permanents |
|---|---:|---:|
| 0015 | 1.35 s / 1.43 s | 19.5 s / 18.9 s |
| 0016 | 1.37 s / 1.29 s | 17.1 s / 17.4 s |

(two pairs each; 258: medians of 11–12 runs, 508: of 5.)

## Fifteenth round: "could this creature gain a keyword?" kept (patch 0017)

On the pumps board (every creature has an activated keyword pump), choosing attackers grew as N^3.4. Block prediction asks `ComputerUtilCombat.canGainKeyword` for every attacker and blocker pair it considers. Each time, it finds the creature's pump ability and checks its cost against all of the controller's mana sources. The answer depends only on the creature, the keywords asked about and the combat, so patch 0017 keeps it in `CombatMemo`. The key is the creature, the keyword set and the combat's attackers-only signature. The answer obeys the same rule as the others: it is reused only if computing it took no id or timestamp and drew no roll except the harmless mana-reservation rolls, which are replayed.

| choosing attackers, pumps board | 258 permanents | 508 permanents |
|---|---:|---:|
| 0016 | 10.5 s | 154 s |
| 0017 | 4.7 s | 34 s |

Quick suite: identical games, −0.6% time (few real games have many keyword pumps). Verify mode found 0 mismatches.

## Sixteenth round: one memo scope for every next-combat prediction (patch 0018)

The memo's scope opened only inside `notNeededAsBlockers`. But the AI also predicts the next combats from `predictNextCombatsRemainingLife` in other places: deciding whether to hold back blockers, evaluating whether a spell is safe to cast, and planning attacks. Every one of those calls started with an empty memo. Patch 0018 opens the scope in `predictNextCombatsRemainingLife` itself. When that runs inside an open scope, the scope is shared, as before.

- Quick suite: identical games, −13.8% time. Verify mode: 6.95 million reused answers, 0 mismatches. 1,334 answers were impure, so they were recomputed.
- The quick suite's ordinary games alone, one game at a time: 27.9 s → 23.9 s (−14.3%), identical.
- Choosing attackers on the mixed board at 258 permanents: unchanged (1.36 s / 1.33 s before, 1.38 s / 1.33 s after; that path already had the scope).

## Seventeenth round: one memo scope for every block assignment (patch 0019)

A profile of block prediction on the pumps board (258 permanents) showed `canGainKeyword` at 82% of samples, although 0017 keeps its answers. `AiBlockController.assignBlockers` opened a memo scope only when an attack prediction called it. When the AI really declared blockers, or `DestroyAllAi` or `ComputerUtilCard` predicted blocks, nothing was kept. Patch 0019 opens the scope in `assignBlockers` itself. The answer keys already include the blocks made so far, because attack prediction assigns blocks inside a scope.

| predicting blocks against 10 attackers | 258 permanents | 508 permanents | k |
|---|---:|---:|---:|
| pumps board, 0018 | 1.58 s | 9.72 s | 2.68 |
| pumps board, 0019 | 0.10 s | 0.49 s | 2.30 |
| mixed board, 0018 | 0.125 s | 1.11 s | 3.23 |
| mixed board, 0019 | 0.068 s | 0.61 s | 3.23 |

Choosing attackers, one run each at 508 permanents: pumps 33.6 s → 29.3 s, mixed 19.3 s → 16.3 s.

Quick suite: identical games, −0.7% time. Verify mode: 0 mismatches. That covers 7.2 million reused answers on the quick suite and 0.5–5.1 million on the pumps, mixed and lure boards.

## Eighteenth round: pump costs checked once per ability (patch 0020)

After 0019, `canGainKeyword` was still 40% of choosing attackers on the pumps board. Its answer is kept per creature, keyword set and attacker signature, and the attacker signature differs between most of the combats the AI tries. The costly part inside it, "can the controller pay for this pump ability?", depends on neither the creature nor the combat. Patch 0020 keeps that answer per ability for the whole scope.

- Pumps board, choosing attackers: 27.5 s → 24.0 s at 508 permanents; unchanged at 258 (3.45 s / 3.42 s).
- Quick suite: identical games, −0.8% time (within noise).
- Verify mode on the pumps and mixed boards: 0 mismatches.

What is left on that board is that each `notNeededAsBlockers` call opens its own scope, so every pump cost is checked again for each attack the AI considers. One scope over the whole attack declaration would keep the answers between those calls. But the memo caches a combat's signature by object identity, and the attack declaration adds attackers to the combat it is building, so this needs the signature to be invalidated when attackers change. It is not done: it would pay only on boards full of keyword pumps.

## Nineteenth round: static abilities looked up only on cards that have them (patch 0021)

A profile of the quick suite on 0020 had `CardState.getStaticAbilities` as the top frame, at 20.6% of all samples. Its cache (patch 0006) is re-validated on every read, and many rules checks read it for every card in the static-ability zones: "can this creature block?", "can this be blocked by that?", "can this be targeted despite hexproof?", alternative costs, and the static-ability pass. `Game.getStaticAbilitySourcesFor(mode)` already returned no cards when no card of the game ever had a static ability of that mode. Otherwise it returned every card in those zones.

Patch 0021 narrows that list inside the AI's unchanged-board windows (the memo scopes, where 0014 and 0015 keep other board values). There it returns only the cards that now have a static ability of one of the modes, worked out once per window. Each caller looks only at static abilities of the modes it passed (all 77 call sites were checked), so the other cards added nothing. The order of the remaining cards is kept. "Can't be blocked by" (`cantBlockBy`) walked the zones itself; it now uses the same list inside a window. `IgnoreHexproofShroud.ignore` scanned every card in the zones; it now uses the hexproof or shroud list when the keyword is one of those. For any other keyword, every static ability can apply, so it still scans every card.

About half of the `getStaticAbilities` samples came from inside memo scopes; the static-ability pass and spell choice run outside them and are unchanged.

- Quick suite: identical games, −9.9% time (233.4 s → 210.3 s; wall time 127.6 s → 110.6 s).
- Verify mode: 0 mismatches of the board values (each kept list is rebuilt and compared on every reuse) on the quick suite and on the mixed, lure and triggers boards.
- Scale benchmark (one run each, 508 permanents): predicting blocks on the mixed board 0.54 s → 0.46 s. Choosing attackers on the mixed and lure boards is unchanged within the noise of single runs.

## Determinism: two runs out of sixty played three games differently

While checking 0021, two quick-suite runs played three of the five games differently from every other run. Those games were qualification/109/0, 170/0 and 62/0, which won on turns 39, 47 and 42 or 53 instead of 50, 85 and 65. One of these runs was a verify-mode run of 0021; the other ran with the combat memo switched off. Every other quick-suite run in `runs/` agreed game for game, 58 runs at one, two, three and five games at a time. These included runs of the same builds with the same settings: a repeat of the memo-off run, and normal runs of 0021 at three threads. So the difference is not caused by any patch. Some state outside a game's own seed affects it rarely.

In qualification/109/0 the first visible difference is on turn 10: which opponent the AI attacks. `choosePreferredDefenderPlayer` picks at random among the opponents whose threat score is close to the highest, so the random stream had already parted earlier without anything showing in the log. Ruled out so far:

- **Thread count:** the same build at two and three threads plays identically.
- **The AI's wall-clock deadline:** the bench sets it to 600 s, and no decision comes close.
- **JVM-wide "seen in this game" flags** (`Game.*_WITHOUT_GAME`, set by cards created outside a game): a traced run set only one, for an event that is always treated as possible.
- **The AI's evaluation thread:** it is created by the game's thread and inherits that game's random generator.

Two runs with all five games at once played normally too. Not yet checked: caches shared across games, such as `Card.getCardForUi`'s `cp2card` and the static maps keyed by `Player` in `DoomsdayPile`. Cards and players of concurrent games can compare equal, because ids are per game since patch 0003.

To find the source the next time it happens, `-Dbench.rngTrace=true` makes the bench write, beside each game log, the number of random draws the game had made at each line (`*.rng.gz`). The first line where two runs' draw counts differ marks where the random streams parted, even when the log lines themselves still match. The log and its hash are unchanged.

What this means for the measurements: a before/after pair that differs in a game is not by itself proof that a change altered play. It should be repeated. All comparisons reported above were identical, so none of them is affected.

## Full-suite check of patches 0013–0021

The full 22-game suite, run by the 0012 and 0021 builds side by side, two games at a time each. The 0012 build is the current jar with the 0012 versions of the ten files that 0013–0021 change put ahead of it. Both runs recorded the random-draw trace.

| | 0012 | 0021 | change |
|---|---:|---:|---:|
| Identical game logs | | 22 of 22 | |
| Expensive games (8), total | 374.0 s | 259.4 s | −30.6% |
| Pathological games (4), total | 348.2 s | 247.9 s | −28.8% |
| Ordinary games (10), run on their own | 221.4 s | 211.9 s | −4.3% |
| Wall time of the suite | 414.8 s | 322.8 s | −22% |

In the side-by-side run of the whole suite the ordinary games looked 29% slower, every one of them. They run last: 0021 reached them while 0012 was still playing its expensive games, and 0012 then played its ordinary games with the machine to itself. The row above is a separate run of only the ordinary games, both builds at once (10 of 10 identical). The largest single gain is the most expensive pathological game, qualification/181/0, at 97.8 s → 46.4 s.

## Per-decision latency (speed benchmark, patch 0021)

The speed benchmark now times every decision of Forge's AI, measured in the bench's seat controller so Forge is unchanged: declaring attackers, declaring blockers, and choosing a spell or ability to play. It reports percentiles per kind, and the baseline's too when it has them. The times are wall-clock, so they include waiting for the CPU when games run side by side. Reading the clock draws nothing from the game's random stream, and the quick suite played identically with the timing on.

The quick suite on 0021 (two games at once):

| decision | count | median | p90 | p95 | p99 | worst | total |
|---|---:|---:|---:|---:|---:|---:|---:|
| choose spell or ability | 15,155 | 2.4 ms | 9.5 ms | 14.9 ms | 53.4 ms | 549 ms | 79.8 s |
| declare attackers | 177 | 9.9 ms | 58.9 ms | 155 ms | 229 ms | 267 ms | 4.7 s |
| declare blockers | 53 | 1.5 ms | 13.8 ms | 41.6 ms | 93.0 ms | 93.0 ms | 0.3 s |

The five games took 132 s, so choosing what to cast is 60% of the game time in real games, and attack declaration is under 4% now. On large synthetic boards attack declaration still dominates (see the scale benchmark), but in the tournament's games the next target is spell choice: `AiController.chooseSpellAbilityToPlay`, with its `getAllPossibleAbilities` and `canPlaySa`.

## Twentieth round: spell-only alternative costs skipped for abilities (patch 0022)

Spell choice is 60% of game time in real games. A large part of it is listing what each card could do (`Card.getAllPossibleAbilities`, 18% of samples), and within that, `GameActionUtil.getAlternativeCosts` (16%). For every activated ability of every permanent, mana abilities included, it asks `StaticAbilityAlternativeCost` for alternative costs. That scans every card's static abilities as soon as any card in the game has ever had an alternative-cost ability, and this call site alone was 5.5% of samples.

All 150 alternative-cost abilities in Forge's card scripts restrict the abilities they apply to with `ValidSA`: 142 to spells (`Spell`, `Spell.Self`, `Spell.Samurai`), and 8 to activated abilities (Equip, Cycling, Unearth, Power-Up, Crew). A `Spell…` restriction requires the root ability to be a spell (`SpellAbility.isValid`). Patch 0022 notes in the game when an alternative-cost ability that could apply to something else is created, copied or moved, the same way 0007 notes "can't be blocked by" abilities that apply to other creatures. "Something else" means `ValidSA` missing or inverted, or an alternative that is not `Spell…`. The note is taken again when `ValidSA` or `InvertValidSA` is set or removed later. Until such an ability exists, an ability that is not a spell gets no alternative costs without the scan.

- Quick suite, two A/B runs: −2.6% and −1.8% time, identical games both times (median per-game ratio 0.97 both times).
- The gain is smaller than the call site's share. In games where some deck has an Equip or Cycling alternative cost, the flag is set and the scan stays.

- Full suite (22 games, four at a time, random-draw trace on) against the 0021 full-suite run: 22 of 22 game logs identical.

Not done: when a spell is cast from an alternate state (the back of a modal double-faced card, an adventure, bestow, prototype), `getAlternativeCosts` copies the card and runs the whole static-ability pass twice per call (5% of samples). The copy takes a timestamp in the prototype case. Avoiding it exactly needs care.

## Twenty-first round: spell choice measured; three attempts rejected (no patch)

Measurements on patch 0022, quick suite (5 games), with counting builds put ahead of the jar:

- **Board evaluation can't be kept across decisions.** `ComputerUtil.evaluateBoardPosition` is cached in `AiCache`, which is cleared at the start of every spell choice (15,155 times). Within a decision it hits 12,128 times and misses 7,768 times. The misses cost 36–44 s of the run's CPU time, almost all of it predicting each opponent's next attack and the AI's blocks. To see what a longer-lived cache could save, each miss was keyed by a fingerprint of the board: turn, phase, stack size, life totals, hands, library sizes, and every permanent's id, tapped and sick state, power and toughness, damage, counters, timestamp and controller. 4,760 misses repeated an earlier fingerprint, but 4,723 of those gave a different answer. 6,663 of the 7,768 computations draw random numbers (the blocking AI's random trades, `AiBlockController.wouldLikeToRandomlyTrade`, whose rolls decide blocks), so the value is not a function of the board. Reusing it would change the random stream and every later decision.
- **A more accurate profile.** Recorded again with `-XX:+DebugNonSafepoints`, so samples are no longer attributed to the nearest safepoint. The earlier "13% in `Card.hasRemoveIntrinsic`" was a misattribution. That method was called 438 million times, all but 22,000 of them on an empty table. The time is in `CardState.getStaticAbilities` (12% of samples), where the cache validation reads `FSnapshotTable.versionOf` of the card's two trait tables (7.7% of samples as self time).
- **Where the static-ability pass spends its time.** `GameAction.checkStaticAbilities` is 24% of samples. 9.5% of all samples come from the state-based check before every priority, and 4.9% from `getAlternativeCosts` for spells cast from an alternate state, which runs the pass twice. Inside the pass, visiting every card is 7% of all samples, and finding affected cards is 5%. A counting build found 79,950 passes visiting 32.7 million cards. 20.7 million of those visits (63%) are library cards, of which 0.5% contribute an ability (characteristic-defining abilities). Battlefield cards are 12% of visits.
- **The two static-ability passes for alternate-state spells.** Inside spell choice, `GameActionUtil.getAlternativeCosts` is 41% of the time, and its two whole-game static-ability passes (CR 601.3e: one with a copy of the card as it would be cast, then one to restore the board) are 29%. A counting build found 7,139 such pairs of passes in the quick suite. 6,831 are for face-down cards in exile, and 4,600 of those are the AI's own exiled cards that no effect lets it play. Skipping the passes would be exact only where no static ability could affect the copy. That means no continuous ability whose affected zone includes the card's zone, and no characteristic-defining or zone-specific ability on the copy. That held for only 308 of the 7,139. The others all have an ability affecting exile (the "you may play cards exiled with …" kind), and whether it applies depends on the face-up copy, so it can't be ruled out before the pass.
- **ETB counterspell check runs saga chapters.** While a spell is on the stack, `AiController.getPossibleETBCounters` looks through every permanent card the AI could cast for an enters-the-battlefield counterspell. For a saga, `checkETBEffectsPreparedCard` evaluates chapter I with the full AI logic (for example `DestroyAi` choosing the best removal target, which predicts combats), even when the chapter is not a counterspell and the answer must be "no". That is 4.3% of samples. Skipping it gives the same answer, but it changes when random numbers are drawn and when the board-evaluation cache fills, so later decisions would differ. It is a candidate for a batch of behavior-changing changes checked statistically, not for an exact patch.

Rejected:

- **One change counter per card for the trait tables** (v30). `FSnapshotTable` got an optional write listener, `Card` kept a counter bumped by writes to its two trait tables and the remove-intrinsic flag worked out on write, and the three `CardState` caches compared the counter instead of the tables' versions. Identical games, −0.4% time (noise). The loads it removed were not the cost: the cache miss on each card moves to the next field read.
- **Cheapest checks first in `hasStaticAbilityAffectingZone`** (v31: mode, layer and affected zone before the conditions). Identical games, −0.2% (noise).
- **One card visit shared by the five replacement layers** (v34). `ReplacementHandler.run` checks each layer (can't happen, control, copy, transform, other) with its own visit of every card in the game. For events other than a move to the battlefield, the variant visited once, kept the cards with an effect of the event's mode, and checked each layer against those, collecting again after any layer that found a replacer. Identical games both times, −1.3% and +0.5% time: no gain. Replacement handling is 6.7% of samples, but almost half of that is the move-to-battlefield check, which this leaves alone. It recomputes static abilities twice per layer for a copy of the entering card.

Not done: skipping library cards in the static-ability pass would remove most of its visits. It is exact only if every way a library card can gain a continuous ability (characteristic-defining abilities, `EffectZone$ Library`, abilities granted by effects, keyword changes, counters) marks the card. That is many mutation points in the rules engine, for an estimated 3–4% of time. (Patch 0025 later did this. The estimate was low: it measured 6.2% of full-suite time.)

## Where attack selection stands (patches 0016–0022, every board)

Choosing attackers, by board composition (one run each, two boards at a time; growth k from time ~ N^k over 108–508 permanents). The starting point of this work was k ≈ 3.5 on the bears board (0008: 160 s at 508 permanents).

| board | 108 | 258 | 508 permanents | k |
|---|---:|---:|---:|---:|
| bears | 0.21 s | 1.3 s | 9.7 s | 2.46 |
| tokens | 0.22 s | 1.7 s | 12.9 s | 2.60 |
| mixed | 0.29 s | 1.2 s | 14.9 s | 2.50 |
| triggers | 0.31 s | 1.7 s | 14.0 s | 2.43 |
| lure | 0.40 s | 0.9 s | 13.8 s | 2.23 |
| pumps | 0.66 s | 11.1 s | 129 s | 3.40 |
| pumps, 0018 | 0.38 s | 4.5 s | 32 s | 2.86 |
| pumps, 0022 | 0.80 s | 3.9 s | 26.5 s | 2.33 |
| bears, 0022 | 0.22 s | 1.4 s | 9.9 s | 2.53 |

Five of the six boards are at or below N^2.5. The exception is a board where every creature has an activated keyword pump. On 0016, each "could this creature gain first strike?" check found an ability whose cost had to be checked against the controller's mana sources. Patch 0017 keeps those answers, and choosing attackers there now grows as N^2.86 (pumps, 0018 row: one run per size). Block prediction alone still grows as N^2.65 on that board (9.6 s against 10 attackers at 508 permanents). It is the remaining gap to N^2.5.

Re-measured on 0022 (pumps and bears, the two boards run side by side, one run per size; sizes 116, 266 and 516 permanents, since the 8 rules-relevant cards are now counted). On pumps, choosing attackers now grows as N^2.33: 26.5 s at 516 permanents, against 129 s on 0016. Block prediction against 10 attackers takes 0.72 s there, down from 9.6 s, after 0019 put the whole block assignment in one memo scope. Bears is unchanged within noise (9.9 s, k = 2.53 against 2.46). Every board is now at or near N^2.5, the target of this work.

## Cumulative: original Forge against patches 0005–0022

**Builds.** The original is Forge at the pinned commit with only the functional patches 0001–0004. It is built by putting the 0004 versions of the 78 files that 0005–0022 change ahead of the jar, and launched without `-XX:-DontCompileHugeMethods`. The current build is 0001–0022 with the JIT flag. Each build played the full 22-game suite alone, four games at once.

| | original | 0022 |
|---|---:|---:|
| Identical game logs | | 22 of 22 |
| Expensive games (8): total / median / worst | 2,407 s / 185 s / 846 s | 305 s / 33.4 s / 57.9 s |
| Ordinary games (10): total / median / worst | 474 s / 33.4 s / 134 s | 144 s / 14.2 s / 21.4 s |
| Pathological games (4): total / median / worst | 1,592 s / 377 s / 465 s | 274 s / 68.7 s / 79.0 s |
| All 22: total | 4,474 s | 723 s (−83.8%) |
| All 22: median / P90 / P95 / P99 / worst | 140 / 453 / 465 / 846 / 846 s | 23.6 / 68.7 / 68.8 / 79.0 / 79.0 s |
| Wall time of the suite (throughput) | 1,287 s | 185.5 s (6.9× the games per hour) |
| Choose spell: total / worst decision | 3,667 s / 388 s | 455 s / 4.3 s |
| Declare attackers: total / worst decision | 302 s / 79.9 s | 24.8 s / 1.1 s |
| Declare blockers: total / worst decision | 25.1 s / 5.6 s | 2.1 s / 0.32 s |

Every game played identically, so the whole gain is exact. The worst single decision went from 6.5 minutes to 4.3 seconds.

**Scaling by board** (`scale`; one run per size, two boards at a time; the lure and triggers originals ran partly next to other benchmark JVMs, so those times may be up to ~20% high). "–" means the size was skipped because a smaller board already took over 30 s per run.

Choosing attackers:

| board | 116 permanents | 266 | 516 | 1016 |
|---|---|---|---|---|
| bears | 3.19 s → 0.13 s (25×) | 52.4 s → 1.34 s (39×) | – → 10.5 s | – → 115 s |
| tokens | 3.46 s → 0.12 s (29×) | 63.5 s → 1.39 s (46×) | – → 13.1 s | – → 131 s |
| mixed | 2.31 s → 0.15 s (16×) | 68.0 s → 1.43 s (48×) | – → 20.7 s | – → 426 s |
| pumps | 14.8 s → 0.41 s (36×) | 487 s → 4.42 s (110×) | – → 31.9 s | – |
| triggers | 3.02 s → 0.20 s (15×) | 63.2 s → 2.13 s (30×) | – → 16.8 s | – → 168 s |
| lure | 3.28 s → 0.32 s (10×) | 7.91 s → 1.20 s (7×) | 107 s → 16.5 s (6×) | – → 382 s |
| artifacts | 0.97 s → 41 ms (24×) | 9.94 s → 0.31 s (32×) | 168 s → 3.02 s (56×) | – → 60.7 s |
| enchantments | 0.92 s → 72 ms (13×) | 14.3 s → 0.50 s (28×) | 213 s → 4.36 s (49×) | – → 73.7 s |

Predicting blocks against 10 attackers, 1016 permanents: bears 19.3 → 2.08 s, tokens 19.3 → 1.33 s, mixed 80.7 → 9.79 s, triggers 25.8 → 2.88 s, lure 29.3 → 2.08 s, artifacts 14.8 → 0.85 s, enchantments 26.3 → 1.08 s (9–24×). On pumps, the original takes 41.9 s already at 516 permanents, against 0.61 s now.

Rules engine at 1016 permanents: recomputing static abilities takes 1–2 ms on every board but one (original 1.4–3.0 ms). Enchantments, where every creature carries a continuous effect, is the exception: 189 → 41 ms. State-based actions take 2–3.5 ms (original 3.0–4.4 ms), and on enchantments 194 → 67 ms. Both still grow faster than linearly on that board (k 1.75 and 2.03 now).

**Largest practical battlefield.** The board size at which one attack decision takes 1 s or 10 s, interpolated log-log between measured sizes:

| board | ≤ 1 s: original → 0022 | ≤ 10 s: original → 0022 |
|---|---|---|
| bears | 85 → 240 | 163 → 509 |
| tokens | 83 → 238 | 157 → 476 |
| mixed | 87 → 234 | 166 → 431 |
| pumps | under 66 → 159 | 105 → 350 |
| triggers | 66 → 204 | 161 → 437 |
| lure | under 66 → 237 | 282 → 454 |
| artifacts | 117 → 374 | 266 → 676 |
| enchantments | 119 → 328 | 239 → 629 |

For a given decision time, the practical board is about 2.8–3.1 times larger. Because choosing attackers still grows as roughly N^3, a 30-times speedup buys only about a 3-times larger board.

**What dominates now.** Choosing attackers at 1016 permanents (bears; JFR with `-XX:+DebugNonSafepoints`, 129 s) spends 80% of its samples in `notNeededAsBlockers` → `predictNextCombat` → `assignBlockersForCombat`. Within that time:

- Per-pair battlefield scans for regeneration and damage prevention: `canRegenerate` and `possibleDamagePrevention` call `getSpellAbilities` on every permanent the controller has, for every pair of creatures (27% of samples).
- Per-pair scans of every card's static abilities for attacking or blocking bonuses: `predictPowerBonusOfBlocker` and `predictToughnessBonusOfAttacker` (23%).
- `staticReplaceDamage`, a scan of the battlefield for a dozen named cards on every damage prediction (15%, inclusive).
- The gang-block value maps in `makeGangBlocks` (10%).

Each of these scans is O(N) and runs inside an O(N²) loop over pairs, which is why k rises past 3 above 500 permanents. The next round removes them.

## Twenty-second round: per-pair battlefield scans done once per prediction (patch 0023)

The cumulative profile at 1016 permanents found four scans of the whole battlefield inside the per-pair loop of block prediction. Each now runs once per unchanged-board stretch (Game.unchangedBoardValue, from 0021). Within the stretch, its callers walk a short list of the cards that matter:

- `ComputerUtil.canRegenerate` and `possibleDamagePrevention`: the activated Regenerate or PreventDamage abilities on the controller's permanents, as (card, ability) pairs in scan order. Before, they called `getSpellAbilities` (which builds a fresh list) on every permanent the controller has, for every creature asked about.
- `ComputerUtilCombat.predictPowerBonusOfBlocker`, `predictPowerBonusOfAttacker` and `predictToughnessBonusOfAttacker`: the continuous static abilities with an Affected parameter, in scan order.
- `Card.staticReplaceDamage`: the battlefield cards with one of the dozen names it handles.

Each caller keeps every check it made before. The lists only skip cards and abilities those checks would have passed over, and they keep the scan order, so the same checks run in the same order with the same random-number calls. Outside an unchanged-board stretch, the code scans as before.

- Quick suite: 5 of 5 game logs identical; 145.8 s → 136.8 s (−6.2%, median per-game ratio 0.923; one build per CPU pair, with an original-build scale run on the remaining core).
- With `-Dforge.combatMemo.verify=true` (every cached list recomputed and compared): 0 mismatches on the pumps, lure and mixed boards.
- `scripts/test.sh` passes.
- Choosing attackers at 516 permanents, baseline and patch side by side, one run each:

| board | 0022 | 0023 |
|---|---:|---:|
| bears | 10.8 s | 4.87 s (−55%) |
| pumps | 31.0 s | 21.4 s (−31%) |
| mixed | 18.8 s | 17.3 s (−8%) |
| lure | 17.6 s | 18.7 s (+6%, noise; 266 permanents: 1.48 → 1.12 s) |

On bears, block prediction against 10 attackers dropped from 184 ms to 18 ms at 516 permanents.

**Tried with it, not kept (yet): no-copy reads of trigger, static and replacement lists (v35).** `CardState.getStaticAbilities()` and the like return a fresh copy of a cached list, and these copies are 18% of all allocated bytes. A read-only variant returning the cached list itself, used in 34 hot loops, played identically. It measured −1.5% on the quick suite (within noise), and on bears at 516 permanents its two runs disagreed: −16% and +15%. It stays out until a repeated measurement shows a gain (see the memory-bound investigation).

**What remains on mixed and lure.** On mixed at 516 permanents (JFR, 0023), 60% of attack selection is in `ComputerUtilCost.canPayCost` for pump abilities, reached from `predictPowerBonusOfAttacker` and `predictPowerBonusOfBlocker`. Within that, `CostAdjustment.adjust` scans every card's static abilities for cost changes (27%), and `getAvailableManaSources` collects the mana sources (38%).

## Twenty-third round: pump costs memoized with their side effects replayed (patch 0024)

On mixed, the remaining time was in `canPayCost` for activated power and toughness pumps. The four pump checks in `predictPowerBonusOfAttacker`, `predictPowerBonusOfBlocker`, `predictToughnessBonusOfAttacker` and `predictToughnessBonusOfBlocker` asked the same question per ability that `canGainKeyword` asks: can the controller pay for this ability? `CombatMemo.canPayPumpCost` (0017) already keeps that answer per ability for the scope. The first version simply routed the four checks through it. It ran 0 mismatches in verify mode, but qualification/109/0 played differently in two runs out of two, so it was not exact.

**Finding the cause.** In verify mode the game matched, so the cached answers were right; something the skipped calls did was missing. Two debug runs narrowed it down:

1. On a reuse, run the real check anyway with the random stream set aside, then replay the recorded rolls. The game matched, so the roll replay is exact and a side effect is missing.
2. The same, but undo every AI-memory change the check made. The game differed, so the side effect is in AI memory.

The first visible difference was which basic lands Migration Path fetched. `ChangeZoneAi.basicManaFixing` weighs each basic land type by the `UNPAID_COSTS` AI memory. A test payment that fails adds its cost to that memory, one new entry per failed check, repeats included. So the AI's land choice depends on how many times it checked costs it couldn't pay during the turn.

**The fix.** `CombatMemo` records the costs a computation adds to `UNPAID_COSTS` (`noteUnpaidCost`, called where the mana AI adds them). A reused answer adds fresh copies of the same costs, just as it replays harmless rolls. This applies to every memoized answer, not just pump costs. Earlier memo patches could in principle undercount these entries as well. Every suite game had played identically, so the undercount evidently never changed a choice there. `canPayPumpCost` also keeps the tap/sacrifice cost memory (`PAYS_TAP_COST`, `PAYS_SAC_COST`) exact: the key holds it as the check found it, and a reuse leaves it as the check left it.

- Quick suite: 5 of 5 game logs identical. Time unchanged (+0.5%, noise): these games have few pump abilities.
- Verify mode over the quick suite: 7.2 million reuses, 0 mismatches, 5 of 5 identical. `scripts/test.sh` passes.
- Choosing attackers at 516 permanents: mixed 17.4 → 9.1 s (−48%), lure 20.1 → 16.9 s (−16%), pumps unchanged (its pumps grant keywords, already memoized by 0017).

`UNPAID_COSTS` is also a candidate for the rare same-build nondeterminism (see "Determinism" below): any cache whose hit pattern can vary between runs changes how many failed checks are recorded, and that count steers land fetches.

## End-to-end throughput: worker counts and JVM configuration (patch 0024)

The full 22-game suite was played under each configuration, alone on the 4-vCPU machine. GC logs came from `-Xlog:gc`. All twelve runs played the 22 games identically.

| configuration | wall time | sum of game times | median / P95 / worst game |
|---|---:|---:|---|
| 1 JVM, 1 game at a time | 394.7 s | 394.5 s | 12.5 / 36.0 / 37.1 s |
| 1 JVM, 2 at a time | 223.5 s | 445.6 s | 16.3 / 43.3 / 46.7 s |
| 1 JVM, 3 at a time | 179.0 s | 530.7 s | 16.9 / 50.3 / 54.1 s |
| **1 JVM, 4 at a time, ParallelGC, 6 GB heap (the default)** | **166.1 s** | 649.2 s | 21.7 / 61.8 / 66.2 s |
| 1 JVM, 6 at a time | 178.1 s | 1,050.0 s | 38.0 / 96.2 / 101.0 s |
| 4 at a time, G1 | 186.1 s | 729.8 s | 25.1 / 68.5 / 76.0 s |
| 4 at a time, ParallelGC, 3 GB heap | 172.4 s | 678.0 s | 23.8 / 61.7 / 66.0 s |
| 4 at a time, 8 GB heap with a 4 GB young generation | 173.7 s | 683.0 s | 22.4 / 67.0 / 72.5 s |
| 4 at a time, transparent huge pages | 170.2 s | 669.5 s | 21.0 / 64.7 / 66.5 s |
| 2 JVMs, 2 at a time each (suite split into halves of equal time) | 209.6 s | 821.9 s | – |

- **Throughput against latency.** Four games at a time give the most games per hour: 2.38 times the throughput of one at a time. Each game then takes 1.65 times as long. Six at a time is slower on both counts.
- **Why four threads don't give four times the throughput.** Four copies of a pure compute loop (no memory traffic) already run 1.2–1.36 times slower each than one copy on these vCPUs. The JIT compiler threads and ParallelGC's collector threads also use the same four cores. Together these explain most of the 1.65 times. At most about 10% is left for memory or cache contention between games. No hardware counters are available in this VM (no `perf`, no PMU), so cache misses could not be measured directly.
- **One JVM beats two.** Two JVMs with two games each took 26% longer than one JVM with four. Each JVM compiles the same hot code (the JIT is about a core's worth of CPU early on), and each game ran slower.
- **GC.** ParallelGC pauses total 9.6–11.6 s per suite at 4 threads (about 6% of the wall time, stopping all games). G1 pauses add up to 40 s, and its suite took 12% longer. A larger young generation and transparent huge pages made no difference beyond noise. The 6 GB ParallelGC default stays.
- **Memory per game.** The heap after collection at four games at once has a median of 1.2 GB and peaks at 2.1–2.2 GB: about 0.3 GB per game typically and up to about 0.55 GB. With 3 GB for four games the suite took 4% longer (505 collections instead of 351). Plan on at least 1.5 GB of heap per concurrent game.
- **Scheduling.** The suite already starts the longest games first. With four threads the wall time (166.1 s) is within 2.5% of a perfect split of the games' total time (649.2 s / 4 = 162.3 s), so reordering can't gain much here. The tournament runner does the same with predicted times: a free thread takes the remaining game predicted to take longest (`GameQueue`). On the recorded ghave-v2 qualification that took 2,558 s against 2,548 s for longest-first with every time known in advance (0.4%).

**Interrupted games.** Each game runs on its own new thread, so thread-local state starts fresh. Every thread-local flag the AI sets is cleared in a `finally` block, and the combat memo and unchanged-board values are scoped the same way. A new test (`InterruptedGameTest`) checks this end to end. It plays a short tournament game, then interrupts two long ones (one cancelled after 3 s on another thread, one stopped by a 3 s timeout), then plays the short game again while the interrupted threads may still be winding down. The two logs of the short game must be identical, and they are.

## Twenty-fourth round: library cards left out of the rules scans (patch 0025)

**Where the time was.** With 0024, the rules engine was the largest part of a full-suite profile. `GameAction.checkStaticAbilities` took 29.1% of all samples, and the state-based-action loop around it 15.2%. Three scans visit every card in the game: `checkStaticAbilities` (continuous static abilities), `TriggerHandler.resetActiveTriggers` and `ReplacementHandler.getReplacementList`. Visits to library cards in those scans were 16.9% of all samples. A Commander library holds about 65 cards per player, about 258 per game, and nearly every visit finds nothing.

**Memory latency, not instructions.** The cost per visit is a chain of dependent loads on cards nobody else touches: the card, its current state, the cached ability list, and the objects the cache checks. Line-level samples put most of it on the first of those loads. One test separated latency from work (v41, not kept). The two trait-change tables a cached ability getter checks were replaced by a counter on the card, so a cache hit no longer loads the tables. Result: 5 of 5 games identical and 0.0% faster. The stall moved to the next load of the same cold card. Only visiting fewer cards could help. (v41 repeated v30 from the twenty-first round without our noticing, and gave the same result. Two independent tries agreeing makes the conclusion firmer.)

**How much skipping library cards could save.** A deliberately wrong probe (v42) skipped libraries in the three scans. The games that still played the same got 15% faster. This was the ceiling for an exact version.

**How many library cards matter.** Counted over the quick suite: 1.3% of library cards have a static ability that can work in the library (characteristic-defining, or with a library effect zone). 2.5% have a trigger with no zone restriction or a library zone. 16% have a replacement effect with no zone restriction, nearly all "this card enters tapped" or similar effects of the `Moved` event.

**The change.** Each library zone keeps, per scan, the cards whose abilities may be active there, in zone order. Replacement scans keep one list per event.

- **Which cards can be skipped.** A card is left out only if the scan's own checks must fail for it in that zone:
  - static abilities: no characteristic-defining ability, every static ability's host is the card, and no ability names the library as its effect zone (default: in play); also no static commands and no counter-granted statics.
  - triggers: every trigger has a zone list without the library, its host is the card, and it was not spawned by an ability (spawned triggers skip the zone check).
  - replacement effects: every effect of that event (`modeCheck`; `ReplaceAddCounter` also answers `Moved` with counters) has a zone list without the library.
  - The card's last known zone must be the library.
- **What the consumers still check.** Every check of the scan still runs on the cards that are visited, so the result is the same set in the same order.
- **Invalidation.** A list is rebuilt when the zone's card list changes (its own version counter, which also catches iterator and reorder changes).
- **Per-card changes.** `Card.abilityInputsChanged` marks a card for a recheck. It runs on every input of the cached ability getters:
  - every change table on the card;
  - a state switch, and the state map;
  - each CardState ability list, the keyword cache, and the type;
  - counters, counter-granted statics and static commands;
  - the last known zone;
  - for a trait: its host, its zone list, its spawning ability and its characteristic-defining parameter.
- **Incremental updates.** At the next use only the marked cards are checked again. The others are not read: the list is a contiguous copy of the zone's cards with one flag each.
- **Copies.** Where an LKI copy of a library card could stand in for it, the scan visits the whole library. That is the static or replacement `preList` and the replacement `LastStateBattlefield`. A sorted array of the library's card ids, kept per list version, decides this without reading any card.

**The per-card update was needed.** In the first version (v44), any change to a library card invalidated the whole library. In these games a static effect on the battlefield changes the types of cards in a library, and every `checkStaticAbilities` removes and re-adds it, so 23% of uses rebuilt the list. Speed: −2.7%. With per-card updates, 0.7% of uses rebuild and 1.3% update a few cards.

**Exactness.** Verify mode (`-Dforge.abilityCandidates.verify=true`) compares every kept or updated list with a fresh one. It also checks that every skipped card really fails the scan's checks.

- Quick suite, verify mode: 650,000 uses, 0 mismatches, 5 of 5 identical.
- Full suite, verify mode: 2.97 million uses, 0 mismatches, 22 of 22 identical.
- Getter calls and their cache builds keep the base order, because the lists are built and updated at the library's place in the scan. The verify runs and every A/B played identically to 0024.
- `scripts/test.sh` passes.

| run | 0024 | 0025 | change |
|---|---:|---:|---:|
| quick suite, both builds at once | 250.2 s | 234.2 s | −6.4% |
| ordinary game 109/0, alone (two runs each) | 16.8, 18.1 s | 15.3, 14.6 s | −14% |
| ordinary game 133/0, alone (two runs each) | 10.5, 9.4 s | 7.5, 8.3 s | −21% |
| full suite, 4 at a time: sum of game times | 649.2 s | 608.7 s | −6.2% |
| full suite: wall time | 166.1 s | 154.8 s | −6.8% |
| full suite: median / P95 / worst game | 21.7 / 61.8 / 66.2 s | 20.0 / 60.6 / 62.8 s | |
| full suite: ordinary games | 139.8 s | 123.0 s | −12.0% |

The full suite played 22 of 22 games identically. Ordinary games gain the most, because their time is mostly rules work. In expensive and pathological games AI search dominates.

**What is left.** After 0025, library visits in the quick-suite profile fell from about 17% to 3.4%. They are now mostly the replacement candidates of `Moved` and the unchanged-board replacement lists. The same scans over graveyards, hands and the battlefield remain. The battlefield is where abilities are active, so an index would skip little there.

## Twenty-fifth round: what is left after 0025, and what can't be made exact (no patch)

A full-suite profile of 0025 (4 games at a time, `-XX:+DebugNonSafepoints`) has these large parts. A method's share includes everything it calls, so the shares overlap.

| part | share of samples | main callers |
|---|---:|---|
| spell choice (`chooseSpellAbilityToPlay`) | 28% | |
| `GameAction.checkStaticAbilities` | 25.7% | state-based actions before each priority; `getAlternativeCosts` (9.1%); move-to-battlefield replacement checks |
| `predictNextCombatsRemainingLife` | 18% | spell choice, attack and block decisions |
| `Card.getLKICopy` | 15.5% | `Game.copyLastState` (12%), from stack resolution and the main loop |

**Last known information copies (`copyLastState`, 12%).** After each stack resolution and at points in the main loop, the game copies every card on the battlefield and in the graveyard. The copies are what "last known information" rules read: a card that leaves play is judged as it last was (CR 608.2h, 603.10). An exact shortcut would reuse the previous copy of a card that hasn't changed since. That needs a reliable "this card changed" signal covering everything a copy contains: characteristics after every layer, counters, damage, attachments, the zone, the controller, and remembered objects. Patch 0025's signal covers only what the cached ability lists read, not the rest. Between two copies, AI speculation and state-based actions also change cards and change them back, so equal-looking values could hide intermediate writes that copies are expected to have missed. Not done: the risk (stale last-known information, the kind of rules error that is hard to see in a log) is large and the gain is at most part of 12%.

**Static-ability passes for alternate-state spells (`getAlternativeCosts`, 9.1%).** To see what a spell cast from an alternate state (an adventure, a face-down card, a split or modal card) would cost, Forge makes a copy of the card as it would be cast, runs the whole static-ability pass, reads the costs, and runs the pass again to restore the board (CR 601.3e). The round-21 count showed that a cheap check can't rule out most of these passes. A lighter version would run the pass on an overlay: only the copy and the effects that could reach it. That is not exact:

- the effects that apply to the copy depend on other effects (CR 613.8 dependency order), which the full pass resolves across the whole board;
- abilities gained during the pass (granted statics, "as long as" conditions) change which effects exist;
- some static abilities are "Always" active and read the whole game;
- the board may not be settled when the AI asks (the AI evaluates spells between priority checks).

An overlay that is right in all those cases is a second implementation of layer 613, with its own timestamp and dependency logic, kept in step with Forge's. Not done. This matches round 21, which found no exact prefilter.

**What else in spell choice is repeated.** The reused information across speculative copies was looked at in rounds 18–24: pump costs (0020, 0024), the combat answers (0016–0019, 0023) and spell-only costs for abilities (0022). What remains is mostly the full static pass above, and the AI's own evaluation of each candidate (`canPlaySa` and the `*Ai` classes), which reads the board through the same rules getters. No further practical, exact change was found. Spell choice stays expensive, but further work there is not justified by the evidence.

**Memory-bound execution.** No hardware counters are available on this VM (no `perf`, no CPU PMU under `/sys/bus/event_source`). So cache misses, branch mispredictions and memory bandwidth can't be measured directly. Indirect evidence:

- Two attempts (v30 in round 21, v41 in round 24) removed loads from a cold card's cache check without visiting fewer cards. Both changed nothing (−0.4%, 0.0%). The stall moves to the next load from the same card. On cards nobody touches, the first load misses, and later loads from the same object are cheap.
- Visiting fewer cold cards worked (0025: −6.2% CPU, −12% on ordinary games).
- Allocation: `Object[]`, `FCollection` and `FCollection$Itr` are 37% of allocation pressure in the JFR sample, from copying card collections. Young collections total about 7 s per full suite.

So compact copies of game state (primitive arrays, bitsets) help only where they replace visits to many cold objects. The candidates for that are the scans already indexed (0006, 0015, 0021, 0025). A data-oriented snapshot of the board for combat or spell evaluation would itself have to be built from the same cold objects each time the board changes, and the AI reads the board through rules getters that run layer 613 on demand. Such a snapshot would be a second rules model. It was not built.

## Randomness and the AI's predictions

**Why predicting combat draws random numbers.** To judge danger, the AI predicts the opponents' next attack and its own blocks (`predictNextCombatsRemainingLife`). The block AI (`AiBlockController`) uses the profile's random trades: with `ENABLE_RANDOM_FAVORABLE_TRADES_ON_BLOCK=true` (the Default profile), a block that trades evenly is made with a chance between `MIN_CHANCE_TO_RANDOMLY_TRADE_ON_BLOCK` (30%) and `MAX_…` (70%), depending on life (`wouldLikeToRandomlyTrade`). These rolls exist for variety in real blocks. The prediction reuses the same code, so it rolls too. Round 21 counted 6,663 of 7,768 board evaluations drawing random numbers, and the same board gave different answers 4,723 times out of 4,760. Those draws also use up the game's single random stream, so every later decision of the game depends on how many predictions ran before it.

**What is deterministic inside.** The parts the rolls don't touch are already kept by exact patches: creature evaluations, "can this attacker kill that blocker" and the other per-pair answers (0016–0019, 0023), and "is my life in danger" where the profile makes its roll irrelevant (0016). What can't be kept exactly is the final answer, because it depends on the rolls.

**Separate streams (experiment E2).** `MyRandom.withSpeculativeStream` gives each prediction its own generator, and the game's stream is not touched. The seed depends only on the game, the turn, whether this turn's combat is still to come, and the two players. A prediction then depends only on the board at that point, and the game's later draws no longer depend on how many predictions ran. The AI's real blocks still roll on the game's stream. This changes which numbers every later draw gets, so it changes games. It is an experiment, not an exact change (results below).

**Stable ordering.** Candidate lists in Forge come from zone order and card ids. Since patch 0003 ids are per game, so they don't depend on other games or on allocation. The ids, timestamps and rolls that speculative queries use up are listed under *What speculative AI queries consume*.

## Behavior-changing experiments, measured by tournament (not adopted)

Three changes keep play legal but change AI decisions or the random stream. They are kept in `patches/forge-experiments/0001-behavior-changing-ai-experiments.patch`. `scripts/setup.sh` does not apply that patch, so the default build is unchanged. Each experiment has its own switch, off by default:

- **E1** `-Dforge.ai.exp.etbCounterPrefilter=true`. While a spell is on the stack, the AI looks for creatures with an enters-the-battlefield counterspell. E1 skips any card that has no enters trigger or first saga chapter of the counterspell's kind. It no longer runs the full AI for other chapters, for example a removal chapter choosing its best target (round 21: 4.3% of samples). The answer is the same, but the skipped AI logic draws random numbers and fills caches.
- **E2** `-Dforge.ai.exp.speculativeRandom=true`. Next-combat predictions draw from their own stream (above).
- **E3** `-Dforge.ai.exp.predictionCache=true`. Implies E2. The danger and remaining-life predictions are kept across decisions within a turn. The key is the arguments plus a fingerprint of the board: turn, whether combat is still to come, the turn player; each player's life, poison, counters, mana pool, hand and command zone; and every permanent's id, controller, timestamp, tapped/sick/phased/face-down state, power and toughness, damage, counters, attachment, type and keywords. Verify mode (`-Dforge.ai.exp.predictionCache.verify=true`) recomputes every reused prediction. On the quick suite: 2,059 hits, 5,471 misses, 0 mismatches.

**Method.** The ghave-v2 tournament configuration (16 decks, 200 qualification pods, each deck in 50) was played by the default build and by each experiment. Only qualification games are compared, because the playoffs depend on the standings. Wall-clock comparisons are paired: the default build and the variant played at the same time with two game threads each, so both saw the same machine. Run one after the other, timings were not comparable: E1 took 14% longer even on its games with identical logs, but a repeat of the default build matched the first within 2.3%. The statistical tests are paired by pod:

- **Deck results.** The statistic is the sum over decks of the squared change in qualification points. Its p-value comes from 2,000 random swaps of the two builds' results within pods.
- **Game length and time per game.** Sign-flip tests.

**First E2 (one seed for every prediction).** Every prediction started its stream from the same seed. That stream's first draw is 99, so the first "random trade" roll in each prediction always said no. The AI's picture of combat was biased the same way everywhere, and deck results moved significantly (p = 0.004). The seed now varies by game, turn, phase and players, as above. Results for both versions:

| variant | same winner (of 200) | same winner and length | deck points changed (p) | game length | time, all games | time, games won in both | median game |
|---|---:|---:|---:|---|---:|---:|---:|
| E1 | 188 | 169 | 0.12 | +0.04 turns | +0.7% | +0.6% | +1.4% |
| E2, one seed | 71 | 8 | 0.004 | −0.07 | +4.1% | +13.5% | +1.4% |
| E1+E2+E3, one seed | 71 | 7 | 0.16 | +0.07 | +17.6%¹ | +1.1% | −3.8% |
| E2 | 91 | 7 | 0.06 | −0.23 | +0.1% | +9.3% | +2.2% |
| E1+E2+E3 | 88 | 4 | 0.03 | +0.05 | +4.7% | +14.6% | +4.7% |

¹ One game hit the action limit after 693 s.

None of the changes in game length (p ≥ 0.78) or time per game (p ≥ 0.67) is significant.

- **Throughput.** None of the three makes a tournament faster. E1's 5% on the quick suite does not carry over to 200 games. The prediction cache answers 28% of predictions from the cache, but the games it produces are not cheaper: once the random stream differs, every game is a different game, and their cost varies far more than what the cache saves.
- **Play.** E2 and E3 change almost every game. Deck results move with p between 0.004 and 0.16, and in the same direction each time: the top qualifiers (Enhanced Evolution, First Flight) lose points and the bottom two (Grand Larceny, Landing Party) gain. One 200-game sample per variant cannot tell whether that is a real change in how well the AI plays these decks. Several tournaments with different base seeds per variant would be needed.
- **Fairness.** Seat win counts stay within noise (default 53/46/47/52; the variants range from 39 to 61 for a seat).
- **Decision.** None is adopted. They change play without a measurable speed gain, and the instructions rule out merging behavior changes for speed alone. The patch keeps them reproducible.

## Tournament throughput: the committed results' build against today's

The committed ghave-v2 tournament (`research/results/tournament-ghave-v2`) was played with patch 0005. Replaying it with every patch through 0025 (4 game threads) gives:

| | patch 0005 (committed) | patches through 0025 | change |
|---|---:|---:|---:|
| qualification games with the same winner and length | | 199 of 200 | |
| sum of qualification game times | 10,188 s | 2,458 s | −76% |
| median / P90 / P95 / P99 game | 25.8 / 86.0 / 120.4 / 367.2 s | 9.4 / 18.5 / 26.5 / 41.2 s | |
| slowest game | 1,805 s (pod 112, stopped by the 30-minute safety net) | 225 s (pod 112, stopped at the 100-turn limit) | |
| whole tournament, 220 games | 52 min 24 s | 11 min 8 s | −79% |

The one game that differs is pod 112, which 0005 could not finish within 30 minutes. It now plays to the 100-turn limit, where the placements are decided differently. Spirit Squadron gets one point more and ghave-saprolings one less. That swaps Spirit Squadron and Cabaretti Cacophony (72.5 points) in the qualification ranking, and so between semifinals B and C. Those two semifinals, and the final, are different games. Semifinals A and D play identically. A repeat run of the default build played all 200 qualification games identically, with 2.3% more time.

## JVM: full collections caused by the code cache (not adopted)

A GC log of the full suite on 0025 shows 6 full collections, 5 of them with cause "CodeCache GC Threshold": the JIT's code cache filling triggers them. Full collections took 3.5 s and young collections 6.8 s per suite. Two settings remove most of the code-cache collections:

| setting | full collections | full / young pause time | wall time | games |
|---|---:|---:|---:|---|
| default (240 MB code cache) | 6 | 3.5 / 6.8 s | 146.4 s | |
| `-XX:ReservedCodeCacheSize=512m` | 3 | 2.0 / 7.7 s | 151.4 s | 22 of 22 identical |
| `-XX:-UseCodeCacheFlushing` | 3 | 1.6 / 7.7 s | 146.9 s | 22 of 22 identical |

The full collections saved are offset by longer young collections, and the wall time doesn't improve. The defaults stay.

## Cumulative: original Forge against patches through 0025

Same method as the 0022 comparison above: the same original build and its recorded runs, against 0001–0025 with the JIT flag. The full suite ran alone at four games at once. The scale boards ran two at a time, one run per size.

| | original | 0022 | 0025 |
|---|---:|---:|---:|
| Identical game logs | | 22 of 22 | 22 of 22 |
| Expensive games (8): total / median / worst | 2,407 / 185 / 846 s | 305 / 33.4 / 57.9 s | 265 / 26.9 / 51.4 s |
| Ordinary games (10): total / median / worst | 474 / 33.4 / 134 s | 144 / 14.2 / 21.4 s | 115 / 11.5 / 18.8 s |
| Pathological games (4): total / median / worst | 1,592 / 377 / 465 s | 274 / 68.7 / 79.0 s | 232 / 60.7 / 64.2 s |
| All 22: total | 4,474 s | 723 s (−83.8%) | 612 s (−86.3%) |
| All 22: median / P90 / P95 / P99 / worst | 140 / 453 / 465 / 846 / 846 s | 23.6 / 68.7 / 68.8 / 79.0 / 79.0 s | 19.3 / 60.7 / 61.0 / 64.2 / 64.2 s |
| Wall time of the suite | 1,287 s | 185.5 s | 156.5 s (8.2× the games per hour) |
| Choose spell: total / worst decision | 3,667 s / 388 s | 455 s / 4.3 s | 393 s / 4.0 s |
| Declare attackers: total / worst decision | 302 s / 79.9 s | 24.8 s / 1.1 s | 17.1 s / 0.67 s |
| Declare blockers: total / worst decision | 25.1 s / 5.6 s | 2.1 s / 0.32 s | 1.4 s / 0.28 s |

Choosing attackers (original → 0022 → 0025; "–" = skipped because a smaller board already took over 30 s):

| board | 266 permanents | 516 | 1016 |
|---|---|---|---|
| bears | 52.4 → 1.34 → 0.74 s | – → 10.5 → 5.29 s | – → 115 → 40.9 s |
| tokens | 63.5 → 1.39 → 0.93 s | – → 13.1 → 6.46 s | – → 131 → 48.5 s |
| mixed | 68.0 → 1.43 → 0.83 s | – → 20.7 → 9.50 s | – → 426 → 108 s |
| pumps | 487 → 4.42 → 3.45 s | – → 31.9 → 21.5 s | – → – → 199 s |
| triggers | 63.2 → 2.13 → 1.10 s | – → 16.8 → 7.68 s | – → 168 → 61.1 s |
| lure | 7.91 → 1.20 → 0.91 s | 107 → 16.5 → 15.3 s | – → 382 → 415 s |
| artifacts | 9.94 → 0.31 → 0.21 s | 168 → 3.02 → 1.88 s | – → 60.7 → 23.4 s |
| enchantments | 14.3 → 0.50 → 0.42 s | 213 → 4.36 → 2.76 s | – → 73.7 → 37.9 s |

Predicting blocks against 10 attackers at 1016 permanents now takes 37–79 ms on bears, tokens, artifacts and enchantments (original 15–26 s, 0022 0.85–2.08 s), 0.46–0.71 s on triggers and mixed, 1.47 s on lure and 4.8 s on pumps. Static abilities and state-based actions at 1016 permanents are unchanged since 0022 (1–4 ms; enchantments 45 and 56 ms).

**Largest practical battlefield** (one attack decision within 1 s / 10 s, interpolated as before):

| board | ≤ 1 s: original → 0022 → 0025 | ≤ 10 s: original → 0022 → 0025 |
|---|---|---|
| bears | 85 → 240 → 295 | 163 → 509 → 637 |
| tokens | 83 → 238 → 272 | 157 → 476 → 598 |
| mixed | 87 → 234 → 280 | 166 → 431 → 523 |
| pumps | under 66 → 159 → 153 | 105 → 350 → 391 |
| triggers | 66 → 204 → 258 | 161 → 437 → 562 |
| lure | under 66 → 237 → 272 | 282 → 454 → 467 |
| artifacts | 117 → 374 → 426 | 266 → 676 → 808 |
| enchantments | 119 → 328 → 361 | 239 → 629 → 720 |

For a 10-second decision the practical board is now 1.7–3.9 times the original's (lure 1.7, the others 3.0–3.9). Lure and pumps gained least since 0022. Where their time goes at 0025 has not been profiled yet. The lure result (415 s against 382 s at 1016 permanents) is a single run each, so it is not clearly worse.

**Tournament.** The 200 qualification games of the ghave-v2 tournament take 10,188 s of game time with 0005 (the committed results) and 2,458 s now. The whole tournament takes 11 min 8 s against 52 min 24 s (see *Tournament throughput* above).

**Remaining dominant costs** (0025 profile, full suite):

- spell choice, 28% of samples;
- the static-ability pass, 26%, mostly from state-based checks and alternate-state cost lookups;
- next-combat predictions, 18%;
- last-known-information copies, 12%.

The round-25 analysis covers what is left to try on each and why the remaining ideas are not exact. On large boards, the lure and pumps attack searches are the slowest.

**A faster tournament-scale check.** `bench/speed-suite-tournament.json` replays the 200 qualification games in about 11 minutes, without the playoffs. Its baseline run reproduced all 200 games of the tournament (winner, length and points). Replaying E2 with it reproduced the paired tournament comparison exactly: 91 same winners, 7 also of the same length, permutation p = 0.059 (0.060 in the tournament comparison, with other random swaps), and the same wins by seat. A build's baseline is recorded once and reused, so testing a variant costs one run, not a paired run of twice the work.

## The intermittent test hang: a deadlock when a game is stopped from outside

`InterruptedGameTest` sometimes ran until the build's time limit. Every test now dumps all threads after four minutes (`TestWatchdog`, registered for all tests through `META-INF/services`; `-Dbench.test.watchdogSeconds`), and surefire kills a test JVM after 20 minutes. The first dump caught it:

- The caller's thread ended a cancelled game with `game.setGameOver`. That method is `synchronized` on the `Game`, and it posts an event, so it waited for the bench's tournament event subscriber. Guava serializes a subscriber that is not marked `@AllowConcurrentEvents`.
- The game's own thread was inside that subscriber (holding its lock), which asked `Game.isGameOver`, also `synchronized` on the `Game`.

Each waited for the other forever. The fix ends games only on their own thread. A stop request sets `stopRequested`, and a subscriber registered by the game thread (`StopOnRequest`) ends the game at its next event. Interruption remains as a fallback, and if a game thread still has not stopped after 30 s, its stack is printed with the lock it waits for. Game creation now also counts against the deadline and can be cancelled.

Results:

- `InterruptedGameTest` passed 10 of 10 times, each in a fresh JVM.
- `InterruptionStressTest` (`-Dbench.stress=30`) passed 30 of 30 rounds. Each round plays three long games, cancels two at a random 0.2–2.2 s and lets the third time out after 1–4 s. It then checks three things: every caller returned within 60 s, no game thread was left running, and a reference game played afterwards still has the same log hash, so no state leaked into later games.

## Twenty-sixth round: state shared between games (patch 0026)

The earlier determinism section left caches shared across games unchecked. An audit of every static mutable field in `forge-game` and `forge-ai` found these, fixed by 0026:

- **Doomsday plans keyed by `Player`.** `DoomsdayPile` kept the pile it was building in a `WeakHashMap<Player, …>`. `Player.equals` compares ids, every game numbers its players from the same start, and the game copies the AI simulates on keep the ids. So a plan could be handed to another game's player running at the same time, or between a game and its copies. When an entry went away depended on garbage collection. The plans are now keyed by the player object itself (weak identity keys).
- **Solver caches evicted by other games.** `ElfLoop` and `TideSolver` remembered their answers in one static map, cleared when it passed 64 entries. The limit counted every game's entries, so when a game's answers were forgotten depended on what the other games were doing. Their keys don't cover the whole position, so an answer worked out again can differ. Each game now has its own map. The keys also included `System.identityHashCode(game)`, which two games can share; that is gone too.
- **Static `HashMap`s filled from every game thread without synchronization:** the counter types (`CounterCustomType`, `CounterKeywordType`), keyword sets per card name (`Keyword.getKeywordSet`), and `Card.getCardForUi`. Concurrent writes to a `HashMap` can lose entries or corrupt it. The values themselves are safe to duplicate: the counter types are records of a string or of a record, so two copies made by racing threads compare equal. These are now concurrent maps that give out one object per name.
- **Game ids** came from an unsynchronized `++maxId`, so two games created together could get the same id. The AI's timeout tracker and SimAudit key by it. It is now atomic.

Other shared state is harmless:

- maps keyed by `Game`, which uses identity equality and is reachable only by its own game (`RunawayLoop`, `TriggerLoopPlan`, `TokenInfo`);
- complete-key caches whose answers don't depend on when they are filled (`DeckPlan`, `DoomsdayPile.WINS`);
- statistics and trace fields;
- the `*_WITHOUT_GAME` flags, which only make a shortcut more cautious.

No benchmark deck uses Doomsday, High Tide or the Elves combo, so the suites were not expected to change. They didn't:

| check | games | identical logs |
|---|---|---|
| tournament suite, 4 workers | 200 | 200 |
| tournament suite in reverse order, 6 workers, while another 4-worker run used the same 4 cores | 200 | 200 |
| full suite, 1 worker (no concurrency) | 22 | 22 |
| full suite, 2 workers, identity hash codes shifted by 1 and by 7 draws at the start of each game (`-Dbench.perturbIdentityHash=N`; three JVMs at once) | 22 + 22 | 22 + 22 |
| earlier baseline runs of this build replayed against each other (4 workers alone, 2 workers beside another JVM, different orders) | 1,600 | 1,600 |

The identity-hash runs check that no decision depends on the iteration order of a collection hashed by object identity. HotSpot draws identity hashes from a per-thread sequence, so shifting the sequence shifts every hash.

No same-build divergence has been seen since 0021. The two runs that diverged then (one in verify mode, one with the memo off) have not been reproduced. The audit found no remaining source that the benchmark decks can reach, but that is not proof that none exists. To make the next occurrence diagnosable, the speed comparison now prints, for each differing game, the first line where the two logs part. With `-Dbench.rngTrace=true` it also prints the first line where the random draw counts part, which comes before any visible difference.

## Twenty-seventh round: lure and pump boards (patch 0027)

These were the two slowest boards for choosing attackers at the end of round 25: lure 415 s at 1016 permanents, pumps 21.5 s at 516.

**Lure.** A JFR profile of choosing attackers at 516 permanents had 98% of the time in `CombatUtil.mustBlockAnAttacker`, called from `canBlock` for every attacker–blocker pair:

- 84% was in `getBlockCost`. For each lure attacker it walked every card in the game, looking for "can't block unless you pay" static abilities.
- Once that was gone, the rest was `Combat.getBandOfAttacker` and `getDefenderByAttacker`. Each scanned every attacking band, and both are called for every attacker inside a loop over attackers: O(A²) per pair.
- After that came `Combat.getAttackers`, a new hashed collection built for every pair.

**Pumps.** 58% was the pump cost check (`canPayCost`). Within it, both `CostAdjustment.adjust` methods hashed every permanent into a new collection on every call, to find cost-raising and cost-reducing statics (51%). `Player.staticReplaceDamage` merged every battlefield and hashed every card name to find a handful of named damage doublers (16%).

The changes, each giving the same answer as before:

- `getBlockCost` looks only at cards with a `CantBlockUnless` static ability, through the mode index that `getAttackCost` already uses (patches 0006/0021). `StaticAbility.getBlockCost` returns null for any other ability.
- `Combat` keeps an index from each attacker to its band and from each band to its defender, plus the attacker list. It is rebuilt when a version counter changes. Every change to the bands happens inside `Combat`: the copy constructor, `addAttacker`, `removeFromCombat` and `endCombat`. Each bumps the counter after the change.
  - The lookups keep their first-match semantics: the first band in multimap order that contains the card (by `Card.equals`, as `AttackingBand.contains`), and the first defender in entry order.
  - The AI's parallel attack futures can read while another thread changes the bands. An index built during a change carries the version from before it, so it is not used afterwards.
- `mustBlockAnAttacker` reads the attacker list from the index (`getAttackersView`). It does not change the combat. `getAttackers()` still returns a fresh mutable copy for other callers.
- `CostAdjustment` builds no collection.
  - When the game has never had a static ability of the modes it looks for, it looks at nothing. If the host card belongs to another game or to none, it scans as before.
  - Otherwise it visits the same cards in the same order: each player's battlefield, the stack, each player's command zone, then the host if it was in none of them. A card is in one zone of one player, so the old collection had no duplicates to drop.
- `Player.staticReplaceDamage` uses the unchanged-board cache that `Card.staticReplaceDamage` already uses: the named cards, collected once per prediction.

Tests (`CombatRulesTest`, with the expected values taken from the rules, so they hold with or without the shortcuts):

- a lure attacker against a free blocker and against a blocker with a block tax (Qal Sisma Behemoth);
- the band index against a scan of the bands, after each of 400 random adds, band joins and removals, and in a copy of the combat;
- a pump ability's cost with Training Grounds on either side and with Suppression Field;
- damage doubling (Furnace of Rath) on a changing and on an unchanged board.

Validation:

- full test suite passes;
- quick suite 5 of 5 identical (paired run, −0.8%);
- tournament suite 200 of 200 identical, both for the first version and for the final one.

Tournament time changed by −10.1% and −4.2% in those two runs. Sequential tournament runs differ by that much on identical builds, so the tournament gain is a few percent, not a precise number. In the final run, choosing attackers dropped from 101.4 s to 89.5 s summed over the 5,491 decisions (P99 129 → 111 ms), and the slowest spell choice from 23.8 s to 15.2 s.

**Scaling, every board** (`scale`, one run per size, two boards at a time as for 0025). Choosing attackers, 0025 → 0027:

| board | 266 permanents | 516 | 1016 |
|---|---|---|---|
| lure | 0.91 → 0.12 s | 15.3 → 0.80 s (−95%) | 415 → 4.9 s (−99%) |
| pumps | 3.45 → 1.90 s | 21.5 → 7.7 s (−64%) | 199 → 38.7 s (−81%) |
| bears | 0.74 → 0.47 s | 5.29 → 2.46 s | 40.9 → 16.8 s |
| tokens | 0.93 → 0.85 s | 6.46 → 3.59 s | 48.5 → 23.0 s |
| mixed | 0.83 → 0.59 s | 9.50 → 4.90 s | 108 → 33.3 s |
| triggers | 1.10 → 1.05 s | 7.68 → 5.46 s | 61.1 → 42.7 s |
| artifacts | 0.21 → 0.23 s | 1.88 → 1.25 s | 23.4 → 14.9 s |
| enchantments | 0.42 → 0.26 s | 2.76 → 1.88 s | 37.9 → 18.9 s |

Every board gains at 516 and 1016 permanents. The band index and the attacker list serve every combat check, and the cost scans every pump. At 116 permanents some boards measured slower (bears 0.07 → 0.17 s). The 0027 runs started at 116 and the 0025 runs at 66, so the 116 column of the 0027 run is the first, least warmed-up measurement. Lure no longer grows faster than the other boards: its exponent over 116–1016 is 1.5, against 3.2 before.

Predicting blocks against 10 attackers at 1016 permanents: lure 1.47 → 0.12 s, pumps 4.8 → 0.26 s, mixed 0.71 → 0.14 s, triggers 0.46 → 0.33 s, the other boards 19–74 ms.

**What is left on these boards.** Pumps remain the slowest at 1016 permanents. What remains there is the AI's mana payment search for each pump (`ComputerUtilMana.getSourcesForShards`, grouping every mana source by color for each check) and the combat predictions that call it. The pump-cost memo (0020, 0024) already shares answers within a prediction. Sharing them across predictions would need a signal that the mana sources have not changed, which the rules engine does not provide. On every board, `mustBlockAnAttacker` still visits every attacker for every pair (now without allocation), so choosing attackers remains about quadratic in creatures. A lure-free shortcut would have to know that no attacker's keywords changed, which is the same missing signal.

## Twenty-eighth round: the homogeneous boards (patch 0028)

After 0027, choosing attackers on the bears board (Grizzly Bears only: the homogeneous case) took 16.8 s at 1016 permanents. A JFR profile at 1016 showed two costs that every board shares.

**The lure loop on boards without lure.** `mustBlockAnAttacker` is called for every attacker–blocker pair. It still visited every attacker and scanned its keywords for lure wordings (22% of the samples), finding none. While the AI predicts on an unchanged board (`Game.isUnchangedBoard`), keywords don't change. So 0028 keeps the attackers that have a lure keyword in the unchanged-board cache, keyed by the combat and its band version (0027), and the loop visits only those, in the same order. Outside a prediction it visits every attacker as before. The unchanged-board stretch is the signal round 27 found missing, though only inside a prediction. Real block declarations and legality checks still visit every attacker.

**Attack evaluation outside the memo.** `shouldAttack` evaluates each candidate attacker against every possible blocker (`SpellAbilityFactors.calculate`: `canDestroyAttacker`, `canDestroyBlocker` and creature values). That ran outside any memo scope: 0018 and 0019 opened scopes for next-combat and block predictions, not for this. So every `canDestroyBlocker` collected the board's combat triggers again, card by card. That alone was 18 million `getTriggers` calls in one decision at 516 permanents, all of them cache hits that still cost a validation and a copy each. 0028 opens a memo scope around `calculate`, as 0018 and 0019 did for their computations:

- `calculate` only reads the board.
- The memo's existing rule still applies: an answer is reused only if computing it took no id or timestamp and drew no roll other than the mana-reservation rolls it replays.
- A new scope starts for each attacker, so adding attackers to the combat between calls cannot leave stale answers.

A finding on the way: the trigger-list cache (patch 0008) was not missing. An instrumented build counted 18,255,017 lookups and 0 misses on the bears board. The JFR samples credited to `CardState.buildTriggers` belong to the cache-hit path, attributed to the wrong method by inlining (the profile ran without `-XX:+DebugNonSafepoints`). The cost was the number of calls, not rebuilding.

Choosing attackers, single runs, 0027 → 0028 (variant classes ahead of the 0027 jar):

| board | 516 permanents | 1016 |
|---|---|---|
| bears | 2.46 → 2.34 s | 16.8 → 7.9 s (−53%) |
| mixed | 4.90 → 4.04 s | 33.3 → 25.9 s (−22%) |
| lure | 0.80 → 0.73 s | 4.9 → 4.5 s |

Exactness:

- Verify mode (`-Dforge.combatMemo.verify=true`, every reused answer and every unchanged-board value recomputed and compared) found 0 mismatches on the quick suite (7.3 million reused answers, 2,599 impure ones recomputed) and on the bears, lure, mixed and pumps boards (0.5–6.8 million each).
- Quick suite: 5 of 5 identical (paired, −0.4%).
- Full test suite passes.
- Tournament suite: 200 of 200 identical.

In that tournament run, choosing attackers took 73.7 s summed over the 5,491 decisions, against 89.5 s with 0027 and 101.4 s with 0025 (P99 111 → 86 ms, slowest 9.4 → 7.1 s). The whole suite took 2,436 s of game time, against 2,666 s in the final 0027 run. Sequential tournament runs differ by several percent, so only part of that −8.6% is the patch.

The large-board test (`LargeBoardPerfTest`), run on the built 0028 with one board at a time, measured these times for choosing attackers at 516 permanents: lure 0.69 s, pumps 3.97 s, mixed 3.77 s and bears 1.59 s. The scale runs above ran two boards at a time, which is slower, so these numbers can't be compared with them. They are now the test's reference values.

## How changes are checked, and where this work stops

**Workflows, from fastest to slowest** (4-core VM):

| check | what it answers | time |
|---|---|---|
| `scripts/test.sh` | the rules tests, the engine tests, and interrupted games leaving no state behind | a few minutes |
| `scripts/ab.sh CLASSDIR` | a change compiled ahead of Forge's jar against the current build, both playing the 5-game quick suite **at the same time** (2 games each). Did every game play the same? Paired time change. | about 2 min (two identical builds: 5 of 5 identical, −0.9%) |
| `scripts/run.sh speed --baseline …` | the 22-game suite: percentiles per group, per-decision latency, a log hash per game | about 3 min at 4 threads |
| `scripts/run.sh speed --suite bench/speed-suite-tournament.json --baseline runs/tsuite-base` | all 200 qualification games. For changes that alter games, it also compares outcomes and deck points. | about 11.5 min |
| `mvn -f engine/pom.xml test -Dtest=LargeBoardPerfTest -Dbench.perf=true` | attack and block decisions on the lure, pumps, mixed and bears boards at 516 permanents, against limits; writes `engine/target/perf/large-boards.tsv` | about 2 min |
| `mvn -f engine/pom.xml test -Dtest=InterruptionStressTest -Dbench.stress=30` | 30 rounds of cancelled and timed-out games, each followed by a reference game that must play the same | longer; run before changing game threads or stopping |
| `scripts/run.sh scale --board B --sizes …` | how an operation grows with the board, up to 1016 permanents | minutes to an hour, depending on board and sizes |

**Same-time controls.** Tournament runs of one build, one after the other, differed by up to 6% (0027: −10.1% and −4.2% for the same change). Builds run side by side on the same machine see the same load, and their paired difference is far steadier. So a change is screened with `ab.sh`, and a time is claimed from the full or tournament suite only when it is several times that noise.

**Equivalence is not correctness.** An identical log hash shows that a change did not alter play. It does not show that Forge plays by the rules. If the rules were already wrong, both builds are wrong the same way, and a board state the suites never reach is not covered at all. So each shortcut also has a rules check of its own, with the expected value taken from the card text: `CombatRulesTest` for 0027, and `EngineTest` and `PureLogicTest` for the deck and engine logic. Verify mode (`-Dforge.combatMemo.verify=true`) recomputes every reused answer and compares the two, on any game or board, including the scale boards no tournament reaches.

**Stopping criteria.** A change was kept only if it played every suite game identically, or else was measured by tournament as a behavior change and kept apart from these patches. It also had to gain beyond the paired noise. These were tried, measured and rejected, and are not worth repeating without new evidence:

- removing loads from a cold card's cache check without visiting fewer cards (v30, v41): 0.0% to −0.4%;
- no-copy reads of cached ability lists (v35): within noise;
- reusing last-known-information copies of unchanged cards: no reliable change signal;
- an overlay static-ability pass for alternate costs: a second implementation of layer 613;
- a compact board snapshot for the AI: a second rules model, built from the same cold objects;
- G1, two JVMs instead of one, larger young generations, transparent huge pages;
- the behavior-changing AI shortcuts of the experimental branch.

**What is left, and why it stays.**

| cost | where | what an exact fix would need |
|---|---|---|
| spell choice's full static-ability passes for alternate states (about 9% of a full suite) | `getAlternativeCosts` | dependency-ordered layer 613 on an overlay |
| last-known-information copies (about 12%) | `Game.copyLastState` | a change signal covering every layer, counter, attachment and remembered object |
| pump mana payment search on large pump boards | `ComputerUtilMana.getSourcesForShards` | a signal that mana sources haven't changed between predictions |
| `mustBlockAnAttacker` outside predictions | real block declarations and legality checks | a signal that no attacker's keywords changed |
| state-based action scans of the battlefield | `checkStaticAbilities` | nothing to skip: abilities on the battlefield are active |

Each of these needs a signal of change that Forge's rules engine does not keep, or a second implementation of part of the rules. That is where the line was drawn: not reimplementing the rules engine.

## The JIT, checked (patch 0016, JDK 21)

The quick suite was run once with `-XX:+LogCompilation` and a JFR recording, two games at once (110 s wall time), to check what the JIT does with Forge after the huge-method flag:

- **Hot methods are compiled by C2.** `CardProperty.cardHasProperty` (16,234 bytes of bytecode) is queued at 6.4 s and C2-compiled at 6.7 s. `AbilityUtils.xCount` (10,697 bytes) reaches C1 at 7.3 s and C2 at 20 s. The combat methods (`makeGoodBlocks`, `canDestroyAttacker`, `canBlock`) are C2-compiled within 22–27 s.
- **Compilations that fail.** 96 failures, 86 of them "retry without subsuming loads", which HotSpot retries at once (no lasting effect). Six are real bailouts: C1 runs out of registers on `cardHasProperty`, `xCount`, three `CardFactoryUtil.add*Ability` methods and `EffectAi.checkApiLogic`. The first two still reach C2. The last four stay interpreted for the whole run, but together they are under 0.05% of the samples, so splitting them would not pay.
- **Recompilation.** `cardHasProperty` was compiled 39 times (deoptimized, mostly for `unstable_if` and class checks, then recompiled); it is 1.1% of samples. Over the run there were 2,189 deoptimizations and 18,483 compilations.
- **Compiler cost.** The compiler threads spent 109 s of CPU time in the 110 s run: about one of the machine's four cores, mostly early (warm-up) and on recompiles. It is spent once per JVM, so long tournament runs amortize it and short benchmark runs don't. This is also why two benchmark JVMs run side by side compete for CPU early on.
- **Code cache.** 92 MB of compiled code against the default 240 MB reserve, and no "code cache is full" warnings.

Only JDK 21 is installed here, so other JDKs (and Graal) were not compared.

## Cumulative: original Forge against all speed patches (0005–0015 and the JIT flag)

To measure everything together, the full 22-game suite was played by two builds side by side, two games at once each:

- **original:** Forge at the pinned commit with only the functional patches 0001–0004. It was built by compiling the 0004 versions of the 77 files that 0005–0015 change and putting them ahead of the jar, and it was launched without `-XX:-DontCompileHugeMethods`.
- **latest:** patches 0001–0015 with the JIT flag.

| | original | latest |
|---|---:|---:|
| Identical game logs | | 21 of 22 |
| Expensive games (8), total | 1,462 s | 321 s (−78%) |
| Pathological games (4), total | 1,279 s | 259 s (−80%) |
| Ordinary games (10), total | 254 s | 127 s (−50%) |
| All 22 games: total / median / worst | 2,994 s / 104 s / 490 s | 706 s / 31 s / 79 s |
| Wall time of the suite | 1,500 s | 354 s |

The suite takes 4.2 times less time. That understates it slightly: the latest build finished after 354 s, and the original then had the machine to itself. The one game that played differently (qualification/62/0, a win on turn 65 either way) is consistent with the attack-order fix in 0006, the only patch here meant to change play. That game is also one of the three that played differently in two out of sixty runs of a single build (see "Determinism" below), so the difference may not come from 0006. Every later patch was checked game by game to play identically.

## What speculative AI queries consume

When the AI predicts a combat, it asks questions that look read-only but advance game state. Each such question keeps an answer from being reused unless its effect can be accounted for. Found so far, on the combat-prediction paths:

| Where | What it consumes | Status |
|---|---|---|
| `ComputerUtilMana.isManaSourceReserved` (every mana source, every cost check) | one roll, `percentTrue(RESERVE_MANA_FOR_MAIN2_CHANCE)`, made before checking whether any spell is planned; the roll matters only in main phase 2 or cleanup, or for a source held for a planned spell | harmless rolls are replayed on reuse (patch 0013) |
| `ComputerUtilCombat.lifeInDanger` (block and attack decisions, many times per prediction) | one roll `nextInt(80)` for a threshold bonus, plus one per point between the profile's minimum and maximum danger threshold; with equal thresholds (the Default, Hard and Hardest profiles) the first roll is never used | with equal thresholds, replayed on reuse (patch 0016) |
| `AiBlockController.wouldLikeToRandomlyTrade` | rolls the "trade to save a planeswalker" chance for every attacker and blocker pair, also when the attacker isn't attacking a planeswalker | open (the roll's result is unused then, but the call is not memoized) |
| `ComputerUtilCost.canPayCost` for a planeswalker ability that removes all its loyalty | a 50% roll | rare; such answers are recomputed |
| `wouldLikeToRandomlyTrade` for a face-down blocker | builds a copy of the card (`Card.fromPaperCard`), which takes a card id | answers that take an id are recomputed |
| `ComputerUtilMana.payManaCost` in test mode | a failed test adds its cost to the `UNPAID_COSTS` AI memory (one entry per failed check), which `basicManaFixing` reads; it also leaves the `PAYS_TAP_COST`/`PAYS_SAC_COST` memory filled | reused answers add the same costs again (patch 0024); pump-cost answers restore the cost memory (patch 0024) |
| Copies of transforming creatures (`canTransform`), lazily created mana abilities of lands | card ids, timestamps | answers that take an id are recomputed; the land abilities exist long before combat |

The rule in every case: an answer is reused only if computing it again would consume exactly what the reuse replays (nothing, or the same harmless rolls in the same order). That keeps the random stream, and so every later decision, identical. Removing a roll outright (for example, rolling only when a spell is planned) would be cheaper still, but it changes the random stream, so every later game decision would differ. That needs a statistical check of play strength rather than identical-game logs.

## Known limits of the reuse

- **Speed.** Forge re-evaluates static abilities and state-based actions often. Games with large boards (many tokens) slow down sharply late in the game; profiling showed the time is inside Forge's rules engine. This is why a 100-trial run takes hours rather than minutes.
- **AI quality.** Unsteered decisions use Forge's AI, which is reasonable but not expert. Objective steering is a bounded heuristic search (script-based ratings plus verification of the top 3 in a game copy), so results are "best found", never "optimal".
- **Simulation copies.** Forge's game copy does not keep every setting. For example, the Commander starting life is lost in the copy. The steering score therefore uses differences that do not depend on such settings (found and fixed during testing; see `StateMetrics.objectiveScore`).
- **Precon data.** Forge's precon lists are community transcriptions. They are used unmodified but were not independently verified against the printed products.
