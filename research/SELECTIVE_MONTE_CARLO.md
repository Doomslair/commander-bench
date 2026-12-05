# Counted and selective Monte Carlo: a prototype

December 2026, patch 0055. Two switches, both off by default and independent of each other:
- **Counted budget** (`Game.AI_FLAT_MC_ROLLOUTS`; bench `aiSearchRollouts`, `--mc-rollouts N`): a decision may play at most N rollouts, and a turn at most 4 × N (the same ratio as the desktop's 1.5 s and 6 s). With it a game with Monte Carlo replays exactly from its seed.
- **Selective Monte Carlo** (`Game.AI_FLAT_MC_SELECTIVE`; bench `aiSearchSelective`, `--mc-selective`): only decisions with an *escalation reason* are played out; the others keep the heuristics' choice.

Same evidence rule as the [Monte Carlo experiment](MONTE_CARLO_EXPERIMENT.md): twelve games, three deals. They show what the switches do and cost, not whether either makes the AI stronger.

## Bug found and fixed on the way: Monte Carlo inside its own rollouts

The first counted game took 134 s and its Monte Carlo statistics differed between two runs of the same seed (the game itself did not). The cause: `GameCopier` creates the copy's `Game`, and with it the players, before it marks the copy as a simulation copy. `BenchLobbyPlayer` sets the per-player Monte Carlo switch only outside copies (`isSimulationCopy()`), so it set it inside every rollout copy too, and Monte Carlo then searched inside its own rollouts, on the wall clock.
- **Fix** (in patch 0055): `AiController.flatMcSwitchedOn()` ignores a player's override in a copy of the game, as the game-wide switch already was (copies never inherit it).
- **What it affected:** only per-player Monte Carlo in the benchmark (`--mc`, Quick Match, tournament entries with `aiSearch`). The game-wide switch (`aiSearch` for every deck, and every Forge game, which uses only the game-wide switch) was not affected.
- **Effect** on the same game (First Flight with Monte Carlo against Grand Larceny, seed 1, 12 rollouts): the Monte Carlo player's decision time went from 132 s to 12.7 s, recorded Monte Carlo decisions from 486 to 21 (the rest were decisions inside rollouts), and two runs now give the same statistics, not only the same game.
- It also explains the open question of the experiment: Forge's Monte Carlo timer summed to 2.3–2.9 times the bench's timer because the nested decisions were recorded and timed on top of the decisions that contained them. After the fix Forge's sum is 96–98% of the bench's timer in all seven games checked, always below the game's wall time.
- `CountedSearchTest` checks that the rollouts of a counted game stay within the per-turn budget. Before the fix, the measured game used about three times the bound the test allows (161 rollouts per turn against 56). The test was not run against the unfixed build.

## Counted budget

| | wall-clock budget (default) | counted budget |
|---|---|---|
| rollouts per decision | as many as fit in 1.5 s (desktop) | at most N, plus up to 2 to confirm a win |
| lines compared | cut to what the timing of the first rollout says fits | `N / samples per line`, at least two lines |
| a long playout | given up at twice the decision's time | given up after 400 heuristic decisions (`ROLLOUT_STEP_LIMIT`) |
| per turn | 6 s | 4 × N rollouts |
| slow device | Monte Carlo pauses and shrinks after repeated time-outs | never pauses (no time-outs) |
| replays from the seed | no | yes |

**Still on the clock**, as last-resort safety only. None of these fired in the games below:
- the AI timeout: 600 s in the benchmark, and 2 s for one heuristic decision inside a rollout;
- the low-memory check;
- the storm solver's time budget (storm decks only).

**Verified:**
- The same game twice, N = 12, gave identical game logs (same MD5) and identical Monte Carlo statistics, apart from times.
- `CountedSearchTest` does the same on a three-round mirror (N = 6) and checks the per-turn bound.
- In the speed suite (switches off) 22 of 22 games played the same.

**The price:**
- **No ceiling on time.** A counted decision takes as long as its rollouts take. The longest seen was 33 s, in a late, crowded mirror under the selective switch, where the decisions left for Monte Carlo were all late-game "danger" positions.
- **No adjustment to the machine.** A slow machine takes longer instead of searching less, so for a person playing, the wall-clock budget stays the right default.

## Escalation conditions

`FlatMonteCarloPicker.escalationReason` reads the board only: no clock, no randomness, no game copies. The first reason that applies is used:

| reason | condition |
|---|---|
| `stack` | a response to a spell or ability on the stack |
| `danger` | one opponent's creatures together have at least the AI's life in power |
| `reach` | the AI's creatures together have at least some opponent's life in power |
| `targets` | the rollouts compare targets for a play (which creature to remove, steal, pump) |
| `big-play` | a candidate spell of mana value 5 or more, or with X in its cost |
| (`quiet`) | none of these: with the selective switch, the heuristics' choice stands |

**Metrics.** Every decision that reaches the rollouts is tagged with its reason, with or without the switch. `FLATMC-ESCALATION` in the statistics (`summary.txt` of `match`) gives per reason the decisions, how many rollouts decided, how many changed the heuristics' choice, and the rollouts spent. So a run with Monte Carlo everywhere measures what the selective switch would skip.

## Twelve games

Same pairings as the experiment: First Flight vs Grand Larceny, Quantum Quandrix vs Fae Dominion, a First Flight mirror, with Monte Carlo once for each deck or seat. Seed 1, enhanced heuristics, N = 24, one game at a time. Outputs in `runs/mcc/` (local).

| game | Monte Carlo everywhere: winner (MC player?) | turns | MC decision time s | rollouts | changed (quiet) | selective: winner | turns | MC time s | rollouts | changed |
|---|---|---|---|---|---|---|---|---|---|---|
| ffgl-1 (First Flight MC) | First Flight (yes) | 17 | 15.3 | 227 | 8 (0) | First Flight (yes) | 17 | 13.5 | 128 | 8 |
| ffgl-2 (Grand Larceny MC) | First Flight (no) | 19 | 24.1 | 318 | 7 (3) | **Grand Larceny (yes)** | 16 | 12.2 | 105 | 2 |
| qqfd-1 (Quandrix MC) | Fae Dominion (no) | 14 | 17.4 | 247 | 9 (9) | Fae Dominion (no) | 16 | 12.6 | 102 | 0 |
| qqfd-2 (Fae Dominion MC) | Fae Dominion (yes) | 16 | 14.3 | 169 | 5 (4) | Fae Dominion (yes) | 14 | 2.8 | 22 | 3 |
| ffff-1 (seat 1 MC) | seat 2 (no) | 38 | 106.4 | 473 | 21 (7) | seat 2 (no) | 26 | 173.1 | 297 | 10 |
| ffff-2 (seat 2 MC) | seat 1 (no) | 25 | 45.6 | 365 | 13 (4) | seat 1 (no) | 23 | 31.3 | 186 | 4 |

"Changed": decisions where the rollouts chose another line than the heuristics' first choice. In brackets: how many of those were quiet decisions, which the selective switch would have left to the heuristics. A changed decision is not necessarily a better one.

**Where the changes were** (Monte Carlo everywhere, six games):

| reason | decisions | changed | share changed | rollouts |
|---|---|---|---|---|
| danger | 44 | 20 | 45% | 463 |
| big-play | 12 | 8 | 67% | 154 |
| reach | 12 | 7 | 58% | 77 |
| stack | 7 | 1 | 14% | 38 |
| targets | 4 | 0 | 0% | 75 |
| **escalated, total** | **79** | **36** | **46%** | **807** |
| quiet | 92 | 27 | 29% | 992 |

**What this shows:**
- **The conditions select, but weakly.** Escalated decisions changed the heuristics' choice more often than quiet ones (46% against 29%). But quiet decisions were more than half of all decisions and produced 27 of the 63 changes (43%). In one game (qqfd-1) all nine changes were quiet. Skipping quiet decisions would also skip a large share of what Monte Carlo does.
- **Rollouts halve, time does not.** The selective games used 840 rollouts against 1,799 (−53%). The Monte Carlo player's decision time was 246 s against 223 s, because the decisions that remain are the late, crowded "danger" positions, where one rollout costs most: up to 33 s for a decision in sel-ffff-1. Each pair of games also diverged after the first decision that played differently, so the times are not like for like.
- **Consistency check:** in ffgl-1 no quiet decision changed anything, and the selective game is identical to the full one (same log MD5) with 44% fewer rollouts. That is what the switch should do.
- **Winners:** Monte Carlo won 2 of 6 with full search and 3 of 6 selective. The one result that changed is Grand Larceny beating First Flight (selective ffgl-2), the only time Grand Larceny won in the thirteen First Flight–Grand Larceny games of this work (experiment, checks and these runs). One game, one deal: no conclusion.
- **Counted against wall clock:** ffgl-1 with the wall-clock budget (fixed build) played exactly the same game as with N = 24 (184 rollouts, 12.1 s, against 227 and 15.3 s). The counted budget does not change the AI's strength in a way one game could show.

## Where this points

- The board-only conditions miss much of what Monte Carlo changes. The next candidates are measured, not guessed. The tags above can be joined with what the decision was (land, creature, removal, attack), and conditions can be judged by how many changes they keep per rollout spent.
- **Better signal: how uncertain the heuristics are.** Escalate when the heuristics' top two plays are close, which the heuristics already compute and which costs nothing. That needs the heuristics to expose a score; it is the obvious next step.
- **A time cap with a counted budget.** For the benchmark, a counted budget with a high cap on a decision's time (a safety, like the AI timeout) keeps replays exact unless the cap is hit, and reports when it is.
- **Seen in the code, not changed:** when an attack set wins every confirming rollout (reason `wins`), the result carries no attack set, so the heuristics' attack stands. A winning attack other than the heuristics' is thrown away. Fixing it changes play with Monte Carlo on, so it is left for a measured change of its own.
- **Not attempted:** selective Monte Carlo in normal Forge games (it is not in the preferences), escalation for land choices or mulligans, and any tuning of the five conditions.
