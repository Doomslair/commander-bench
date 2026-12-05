# Monte Carlo per player: a first, exploratory comparison

> **Correction (patch 0055).** These twelve games were played while a bug let the per-player Monte Carlo switch reach the rollouts' own copies of the game: the Monte Carlo player also searched inside every rollout ([SELECTIVE_MONTE_CARLO.md](SELECTIVE_MONTE_CARLO.md)). Its decision times, decision counts and override counts below include that nested search, which is also why Forge's timer did not add up. The heuristic comparisons and the audit of gated decisions are unaffected. The same six C-vs-D deals, replayed on the fixed build with a counted budget, are in [SELECTIVE_MONTE_CARLO.md](SELECTIVE_MONTE_CARLO.md#twelve-games): the Monte Carlo player decided 20 to 52 times a game (not 89 to 203), changed the heuristics' choice 5 to 21 times (not 12 to 69), and spent 14 to 106 s.

December 2026. Twelve two-player Commander games, each a single sample. **This is not evidence that Monte Carlo helps or hurts:** twelve games, three pairings, one seed. It shows what the per-player setting does, what it costs and where it acts, and it sets up the next measurement.

## Set-up

Configurations, as the directive names them:

| | heuristics | Monte Carlo |
|---|---|---|
| A | stock Forge (`--ai stock`: every bench improvement off) | off |
| B | stock Forge | on |
| C | enhanced (the bench defaults) | on |
| D | enhanced | off |

- **C vs D** is played directly: same heuristics, Monte Carlo on for one player (`scripts/run.sh match --mc on,off`).
- **C vs B** cannot be played in one game yet: the heuristic improvements are switches on the game, not on a player (about 60 places read them). Instead the same six games were played as **B vs A**. Comparing the two sets asks the same question from the side: does Monte Carlo do more for a player whose heuristics are stock than for one whose heuristics are improved?
- Pairings: First Flight vs Grand Larceny; Quantum Quandrix vs Fae Dominion; First Flight mirror. In each, Monte Carlo went once to each deck (mirror: to the first and to the second seat). Seed 1 everywhere, so both games of a pairing start from the same shuffles. Default limits (25 rounds), a 4-minute safety limit per game (none was reached). One game per run, run one after another, never two at once (Monte Carlo's budget is wall-clock time, so a busy machine would weaken it).
- Commands and outputs: `runs/mcx/<name>/` (`config.json`, `game.json`, `summary.txt` with Forge's Monte Carlo statistics). Not committed (`runs/` is local).

## Results

| run | seats (MC = Monte Carlo on) | winner | won by | game turns | game time s | MC player's decision time s | other player's s | MC decisions | decided by rollouts | rollouts | heuristic choice overridden | held priority | attacks changed | land choices changed |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| cd-ffgl-1 | First Flight MC / Grand Larceny | First Flight | MC | 19 | 31.7 | — | — | 89 | 79 | 519 | 14 | 6 | 6/26 | 0/3 |
| cd-ffgl-2 | First Flight / Grand Larceny MC | First Flight | no MC | 23 | 40.3 | 37.9 | 0.4 | 134 | 100 | 615 | 12 | 0 | 3/20 | 1/4 |
| cd-qqfd-1 | Quantum Quandrix MC / Fae Dominion | Fae Dominion | no MC | 16 | 31.1 | 29.3 | 0.3 | 116 | 92 | 490 | 38 | 1 | 0/18 | 1/13 |
| cd-qqfd-2 | Quantum Quandrix / Fae Dominion MC | Fae Dominion | MC | 26 | 55.1 | 51.9 | 1.3 | 166 | 101 | 645 | 20 | 14 | 3/31 | 0/7 |
| cd-ffff-1 | First Flight MC / First Flight (2) | First Flight | MC | 21 | 47.6 | 45.3 | 0.5 | 148 | 88 | 501 | 16 | 17 | 1/31 | 0/14 |
| cd-ffff-2 | First Flight / First Flight (2) MC | First Flight | no MC | 29 | 68.8 | 65.7 | 0.8 | 203 | 158 | 893 | 69 | 3 | 7/47 | 0/9 |
| ba-ffgl-1 | First Flight MC / Grand Larceny | First Flight | MC | 19 | 32.1 | 30.0 | 0.3 | 99 | 87 | 574 | 15 | 8 | 7/30 | 0/3 |
| ba-ffgl-2 | First Flight / Grand Larceny MC | First Flight | no MC | 21 | 42.6 | 40.0 | 0.5 | 134 | 100 | 592 | 18 | 0 | 2/19 | 1/5 |
| ba-qqfd-1 | Quantum Quandrix MC / Fae Dominion | Fae Dominion | no MC | 16 | 34.8 | 33.1 | 0.3 | 126 | 95 | 515 | 37 | 0 | 0/17 | 1/18 |
| ba-qqfd-2 | Quantum Quandrix / Fae Dominion MC | Fae Dominion | MC | 18 | 28.4 | 26.1 | 0.7 | 127 | 72 | 514 | 14 | 3 | 0/29 | 0/2 |
| ba-ffff-1 | First Flight MC / First Flight (2) | First Flight | MC | 23 | 48.6 | 46.2 | 0.5 | 172 | 99 | 537 | 22 | 18 | 2/32 | 0/16 |
| ba-ffff-2 | First Flight / First Flight (2) MC | First Flight | no MC | 31 | 66.1 | 62.9 | 0.7 | 191 | 145 | 807 | 68 | 3 | 0/42 | 0/9 |

Columns: "seats" lists seat 1 first (it takes the first turn). "Decision time" is the bench's timer around each player's spell, attack and block decisions (the first run predates it). The Monte Carlo columns are Forge's statistics for the Monte Carlo player (the only one in the game): decisions that reached the picker, those settled by rollouts, rollouts played, how often the rollouts chose a different play from the heuristics' first choice ("override") or passed with mana up ("hold"), and attack and land choices changed out of those examined.

**What the twelve games show:**
- **Winners.** The Monte Carlo player won 3 of 6 in C vs D and 3 of 6 in B vs A. Every game had the same winner under stock and enhanced heuristics. First Flight beat Grand Larceny 4 times of 4, Fae Dominion beat Quantum Quandrix 4 of 4, and in the mirror seat 1 won 4 of 4, whichever player had Monte Carlo. With these deals the deck and the seat decided the games, not the search. That says nothing about other deals.
- **Monte Carlo changes many decisions.** 12 to 69 plays per game where the rollouts chose differently from the heuristics, up to 18 holds, a few attacks. The games differ from their no-Monte-Carlo counterparts in length (16 to 31 turns) but not in result.
- **Cost.** The Monte Carlo player spent 26 to 66 s deciding per game, against 0.3 to 1.3 s for the other player: 40 to 100 times more. A two-player game took 28 to 69 s, against about 14 s for a 50-turn mirror without Monte Carlo (the `match` command's test game). About 500 to 900 rollouts per game, 3 to 6 per decision.
- **Stock or enhanced heuristics:** no difference in what Monte Carlo did (decisions, overrides, cost) that twelve games could show.

**Forge's own decision timer does not add up.** Forge's statistics (`avgMs` times `decisions`) give 60 to 184 s of Monte Carlo decision time per game, more than the whole game's wall time (28 to 69 s) and 2.3 to 2.9 times the bench's timer around the same decisions. *Found later:* the decisions inside the rollouts were recorded and timed too, on top of the decisions containing them (see the correction above). On the fixed build Forge's sum is 96–98% of the bench's timer.

## Which decisions Monte Carlo gates

A player with Monte Carlo off loses more than the rollouts. These are every place in the AI that asks whether Monte Carlo is on for the player (`flatMonteCarloActive()`, `flatMcSwitchedOn()`), after patch 0053:

| decision | rollouts? | what happens without Monte Carlo |
|---|---|---|
| main-phase play (`usesFlatMonteCarlo`, `FlatMonteCarloPicker`) | yes | the heuristics' first approved play |
| reactive windows: respond, opponent's end step, after blocks (`reactiveMonteCarloMode`) | yes | the heuristics |
| attack refinement (`refineAttackWithFlatMonteCarlo`) | yes | the heuristic attack |
| land choice by rollouts (`FLATMC-LANDS`) | yes | the heuristic land |
| cards marked hard for the AI offered to the rollouts (`isFlatMcOnlyPlay`), discoverable special actions | yes | not played (unless `AI_PLAY_FLAGGED_CARDS` lets the heuristics play them) |
| mana sources not reserved for the next spell (`ComputerUtilMana`) | complements the picker | reserved, as stock Forge does |
| deterministic combo plays (`LoopRunner`, `VaultLoop`, sure wins) | no | available with `Game.AI_SURE_PLAYS` (patch 0031; off by default) |
| landfall payoff cast before the land (`LandfallGuard.payoffsFirst`) | **no** | land first |
| upkeep and draw-step plays held for the main phase (`waitsForMainPhase`) | **no** | played in the upkeep or draw step |
| Stifle on the AI's own sacrifice trigger (`StifleCombo`) | **no** | not done |
| Tinker-style fetch of the deck's win card (`VaultLoop.tinkerPick`) | **no** | the heuristic pick |
| mulligan by deck plan (`useSmartMulligan`, with maximum strength) | **no** | Forge's mulligan, unless the profile sets `FLAT_MC_MULLIGAN` |
| combo pieces kept when the AI edits its deck (`keepComboPieces`) | no (deck building) | removed with the other hard cards |
| madness, Affinity order, sideboarding (patch 0053 made them per player) | no | the stand-ins for Monte Carlo |

The rows marked **no** are deterministic planners that only Monte Carlo players get. So C against D compares the rollouts **plus** a smarter mulligan, landfall ordering and the other rows, not the rollouts alone. Each of those could be offered without Monte Carlo, as patch 0031 did for the combo plays. That is the obvious next step before a larger Monte Carlo measurement, because it separates what the search adds from what plain planning adds.

## What would make this a measurement

- Many more games, with the seeds varied as well as the seats: the 12 games here had 3 distinct deals.
- A deterministic Monte Carlo budget (a count of rollouts instead of milliseconds) so that games replay exactly and the machine's load stops being a variable: done in patch 0055 (`--mc-rollouts N`), see [SELECTIVE_MONTE_CARLO.md](SELECTIVE_MONTE_CARLO.md).
- Per-player heuristic switches, so C plays B directly.
- The bench's pods and tournaments already rank decks over hundreds of games; with per-deck Monte Carlo (this branch) a tournament can give Monte Carlo to some decks only. That is a run of hours and is for the user to start.
