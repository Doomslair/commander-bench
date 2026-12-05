# The AI improvements in normal Forge games

Audit of December 2026: which of Commander Bench's AI improvements live in Forge (and so can reach any game) and which only in the benchmark. Then what patch 0054 changed.

## What a normal Forge game got before patch 0054

Every game Forge hosts (constructed, Commander, quest, gauntlet, and Adventure, including the Realm of Legends duels) is set up by `HostedMatch.startGame`. That set only the Monte Carlo switches from the preferences. The AI improvements of patches 0030–0051 are each a switch on `Game` that is **off** unless something switches it on, and only the benchmark did (`GameRun`). A person playing Forge therefore got:
- the speed patches (0005–0025, 0027, 0028), which have no switch;
- the fixes that have no switch: game isolation and thread safety (0003, 0026, 0045), game copies (0029), and the AI safeguards against repeating a loop (`RunawayLoop`, the loop limits of the combo plans);
- Monte Carlo, when its preference is on (the default), with patch 0031's deterministic plays and the plans that come with it;
- **none** of the heuristic improvements below.

## The improvements, and where each one lives

| improvement | switch on `Game` | patch | lives in | normal games (0054) |
|---|---|---|---|---|
| the heuristic AI plays cards marked hard for it | `AI_PLAY_FLAGGED_CARDS` | 0004 | Forge | on |
| removal aimed at combo pieces | `AI_COMBO_TARGETING` | 0030 | Forge | on |
| deterministic combo plays without Monte Carlo | `AI_SURE_PLAYS`, `AI_COMBO_ASSEMBLY` | 0031 | Forge | off, as in the benchmark (Monte Carlo makes those plays) |
| the combos of every deck in the game, from the decklists | `AI_DECK_COMBOS` | 0032 (+ bench `DeckKnowledge`) | data built by the bench | **off**: it would read a person's decklist |
| board wipes weighed against the hardest-hit opponent | `AI_MULTIPLAYER_WIPES` | 0034 | Forge | on |
| tokens as sacrifice fodder | `AI_TOKEN_FODDER` | 0035 | Forge | on |
| optional sub-effects don't veto | `AI_OPTIONAL_SUBS` | 0036 | Forge | on |
| X paid in life | `AI_LIFE_X` | 0037 | Forge | on |
| creatures with a harmless enters trigger | `AI_HARMLESS_ETB` | 0038 | Forge | on |
| repeated modes of modal spells | `AI_REPEAT_MODES` | 0039 | Forge | on |
| madness outlets without Monte Carlo | `AI_MADNESS_PLAYS` | 0040 | Forge | on |
| free triggers that only help | `AI_FREE_TRIGGERS` | 0041 | Forge | on |
| draws shared with an opponent | `AI_SHARED_DRAW` | 0042 | Forge | on |
| "up to" targets | `AI_UP_TO_TARGETS` | 0043 | Forge | on |
| Auras and Equipment attaching to what the ability made | `AI_ATTACH_CREATED` | 0044 | Forge | on |
| lands chosen for landfall | `AI_LANDFALL_LANDS` | 0046 | Forge | on |
| attacking an open opponent | `AI_OPEN_DEFENDER` | 0047 | Forge | on |
| contextual values: thresholds, tap abilities, trigger targets | `AI_THRESHOLDS`, `AI_TAP_ABILITY_VALUE`, `AI_TRIGGER_TARGETS` | 0048 | Forge | on |
| costs with a benefit; cast order | `AI_COST_BENEFITS`, `AI_SEQUENCING` | 0049 | Forge | on |
| engine effects that had no AI logic | `AI_ENGINE_COVERAGE` | 0050 | Forge | on |
| combo pieces; damage at any opponent | `AI_COMBO_PIECES`, `AI_DAMAGE_ANY_OPPONENT` | 0051 | Forge | on |
| resource engines (Ghave with Ashnod's Altar, drains) | none: `SeatedAiController` | — | **bench** (`ResourceEngine`, 1,039 lines) | not available; see below |

## Patch 0054

- **`forge.ai.AiEnhancements`** names the switches and turns on the set the benchmark uses by default. `-Dforge.ai.enhancementsOff=sequencing,lifeX` leaves out single ones (names in the class), so each stays separately switchable.
- **Preference "AI: Improved Heuristics"** (`MATCH_AI_ENHANCED`, on by default), next to the Monte Carlo preference: Forge's desktop **Preferences** and the mobile settings page, which Adventure uses. `HostedMatch` applies it to every hosted game, so it reaches every game mode without changes to any of them. Off gives stock Forge's heuristics.
- **Forge's simulator** (`forge sim`) follows the preference, or `-ai enhanced|stock`.
- **Independent of Monte Carlo:** the improvements apply with Monte Carlo on or off, and a player's Monte Carlo setting (patch 0053) does not change them. In the benchmark both kinds of player have them too.

**What stays in the benchmark**, and out of normal games:
- determinism: the seeded random stream, `AI_TIMEOUT` raised to 600 s, Monte Carlo off unless asked;
- steering: the goldfish pilot (`PilotController`, `PilotPolicy`, `Steering`, `LoopGuard`), passive opponents, library order and fixtures (`TrialSetup`);
- termination: turn, board and action limits and the safety timeout ([GAME_LIMITS.md](GAME_LIMITS.md));
- instrumentation: decision timing (`SeatedAiController`), trackers, game watch.

## Verification

| check | result |
|---|---|
| `AiEnhancementsTest`: on a real game, `AiEnhancements.apply(on)` sets exactly the switches of the benchmark's default configuration (23 on; sure plays and combo assembly off); `apply(off)` leaves every one off; one name can be left out alone | passes |
| Forge's simulator, First Flight against Grand Larceny, seed 5: `-ai stock` twice gives the same game; `-ai enhanced` a different one (Grand Larceny casts Tower Winder, which the stock AI held for its enters trigger) | the setting reaches the game |
| benchmark games: the bench sets its own switches, as before | 22 of 22 identical in the speed suite |

**Not verified:**
- A game started from Forge's desktop menus. `HostedMatch` runs the same `AiEnhancements.apply` that the simulator test exercised, one line after the Monte Carlo switch it already set, but no game was started from the menus.
- The mobile settings page (and so Adventure's settings screen) was not compiled: one of that module's dependencies is served by jitpack.io, which this environment cannot reach. The change is a copy of the Monte Carlo entry beside it with another preference key. GitHub Actions does not build that module either.
- Whether the improvements make the AI stronger in any of these modes. That is measured in the benchmark (precon pods and tournaments, [AI_COMPETENCY.md](AI_COMPETENCY.md)), not in quest, Adventure or constructed games.

## Not integrated yet

- **Resource engines** are bench code: `SeatedAiController` asks `ResourceEngine` for a step before Forge's own choice. Bringing them to normal games means moving the class into `forge-ai` behind a new `Game` switch and calling it from `PlayerControllerAi`. That is a mechanical move but a large one, and the benchmark's games would then have to be checked identical again. They matter only for decks that build such engines.
- **Deck knowledge** for AI-only games (an AI gauntlet, Forge's simulator) could read the decklists without being unfair to anyone. It needs the bench's `DeckKnowledge` (and its optional Commander Spellbook snapshot) moved into Forge.
