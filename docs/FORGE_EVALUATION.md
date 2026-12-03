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

Forge's rules and AI decisions are not modified. `scripts/setup.sh` applies three small patches from `patches/forge/`:
- **0001, deck importer.** Before: a `// Category` heading after `// Commander` (as in Moxfield/Archidekt exports) was skipped as a comment, so the following legendary creatures stayed in the Commander section. After: such a heading starts the main deck.
- **0002, home-screen button.** A "Commander Bench" button that opens the bench window inside Forge's desktop game, shown only when the bench classes are on the classpath.
- **0003, per-game state.** See "Games side by side" below.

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

## Known limits of the reuse

- **Speed.** Forge re-evaluates static abilities and state-based actions often. Games with large boards (many tokens) slow down sharply late in the game; profiling showed the time is inside Forge's rules engine. This is why a 100-trial run takes hours rather than minutes.
- **AI quality.** Unsteered decisions use Forge's AI, which is reasonable but not expert. Objective steering is a bounded heuristic search (script-based ratings plus verification of the top 3 in a game copy), so results are "best found", never "optimal".
- **Simulation copies.** Forge's game copy does not keep every setting. For example, the Commander starting life is lost in the copy. The steering score therefore uses differences that do not depend on such settings (found and fixed during testing; see `StateMetrics.objectiveScore`).
- **Precon data.** Forge's precon lists are community transcriptions. They are used unmodified but were not independently verified against the printed products.
