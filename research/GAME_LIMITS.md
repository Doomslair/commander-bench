# Game limits: what stops a game, and who sets it

Reviewed December 2026, with Quick Match and the **Never timeout** option. Two kinds of limit exist:
- **Benchmark limits** end a game that nobody is watching, so that a tournament finishes and scores every game. They belong to Commander Bench, not to Forge. A normal Forge game has none of them.
- **AI safeguards** stop Forge's AI from repeating an action for ever. They never end a game: the AI stops repeating and the game goes on. They are part of the AI in every game mode.

## Benchmark limits (Commander Bench)

| limit | default | what it guards against | setting | 0 / off |
|---|---|---|---|---|
| turn limit | 25 rounds (100 game turns with 4 players) | a stalled board: a tournament has to score every game | `maxRounds`; tab **Turn limit (rounds)**; `--rounds`; Quick Match **No turn limit** | no turn limit |
| board limit | 1,000 permanents | a runaway token loop growing the battlefield until Java runs out of memory | `maxPermanents`; `--max-permanents`; Quick Match **Stop runaway games** | off |
| action (loop) limit | 500 spells, abilities and land plays in one turn | a loop that never ends a turn (the busiest of 220 recorded tournament games had 162) | `maxActionsPerTurn`; `--max-actions`; Quick Match **Stop runaway games** | off |
| safety limit | 30 minutes of computer time per game | anything the counted limits miss; machine dependent, so a last resort | `gameTimeoutSeconds`; **Safety limit** / **Never timeout**; `--timeout-min` | never times out |
| manual stop | — | the person running it | **Stop**, **Stop match**, closing the match window | always available |

- A game stopped by the turn, board or action limit is scored like a game at the turn limit (survivors by life). These limits count, so they stop a game at the same point on any machine.
- A game stopped by the safety limit is a timeout; the report lists it, with what its last turn was doing.
- The settings are saved with a run (`config.json`, `result.json`). Files written before the board and action limits were settings read with the defaults.
- **Decisions.** The defaults are unchanged, and the benchmark suites keep them: the speed suite's games are identical. A person running a Quick Match can switch any of them off; the window says that a runaway game then ends only by a manual stop or the safety limit. The board limit stays on by default because a token loop can use all of the memory before anyone notices. A tournament switches limits off only through its configuration file or the command line, since it runs unattended.
- **Replays** of recorded games run with the safety limit off, so a paused replay cannot time out. The counted limits stay as recorded, so the replay ends where the game ended.

## AI safeguards (Forge, patched)

None of these ends a game, and none is a benchmark setting. They are counted (no clock), so they don't change reproducibility.

| safeguard | where | limit |
|---|---|---|
| the same ability on a card that keeps coming back as a new object (Felidar Guardian with Saheeli Rai) | `forge.ai.RunawayLoop` | 40 activations per turn; 5 in a Monte Carlo rollout |
| the loop runner of the deterministic combo plans | `LoopRunner.MAX_ACTIVATIONS` | 300 activations |
| each deterministic loop plan (mana, artifact, flicker, goblin, stack loops...) | `*Plan.LIMIT` | 60 to 150 steps |
| solvers (storm, tide, elf loop) | `StormSolver`, `TideSolver`, `ElfLoop` | 200 to 400 nodes or steps; storm at most 4 solves a turn |

**Monte Carlo budgets** are a different thing: they limit how long the AI thinks, not how long a game lasts (1.5 s a decision and 6 s a turn on the desktop). They are wall-clock time, which is why a game with Monte Carlo on can't be replayed exactly from its seed, unless the benchmark's counted budget is used instead (`--mc-rollouts N`, patch 0055: N rollouts a decision, 4 × N a turn, playouts cut after 400 heuristic decisions; [SELECTIVE_MONTE_CARLO.md](SELECTIVE_MONTE_CARLO.md)).

## Forge itself (stock rules engine)

These are in every Forge game, interactive or not, and are not settings:
- **Mandatory loops end in a draw** (rule 104.4b): a game whose stack passes 999 objects, or a mandatory trigger that keeps coming back before the stack clears, is a draw for everyone (`MagicStack.add`).
- **Repeat effects with a maximum** stop at it (`RepeatEffect`; for Helm of Obedience against a replacement effect the game goes on from where the loop was broken).

Stock Forge has no game-length limit and nothing that ends a loop of optional actions: that is the job of the AI safeguards above when the AI plays, and of the player otherwise.
