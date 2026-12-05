# Commander Bench guide

Everything the [README](../README.md) leaves out: how each mode works, its settings, and what the numbers mean.

## Playtest a deck in Forge

**1. Import the decklist.** It's plain text, one card per line, with `// Headings` for sections:

```
// Commander
1 Ghave, Guru of Spores

// Saproling production and Fungi
1 Slimefoot, the Stowaway
...
// Lands
5 Forest
```

The card under `// Commander` becomes the commander. Any other `// Heading` (Ramp, Lands, Card advantage…) is just a group of main-deck cards. `Commander`/`Deck` lines without slashes, `*CMDR*` markers and set codes like `(C21) 263` also work. The import reads:

- a saved file: `scripts/import-deck.sh decks/ghave-saprolings.txt`
- a paste: run `scripts/import-deck.sh`, paste the list, then press Ctrl-D (in Git Bash: Ctrl-Z, then Enter)
- the clipboard: `scripts/import-deck.sh --clipboard`

```
Deck:       ghave-saprolings
Commander:  Ghave, Guru of Spores
Cards:      100 resolved, all supported by Forge
Note:       Forge's AI may play these poorly (fine when you play them yourself): Beast Within, Ghave, Guru of Spores, ...

Saved ~/.forge/decks/commander/ghave-saprolings.dck
Play it in Forge (scripts/forge.sh): Constructed > Format: Commander > Commander Decks > "ghave-saprolings".
```

Options:

| Option | Effect |
|---|---|
| `--name "Deck name"` | Sets the deck name. Without it, the file name is used, or the commander's name for a paste. |
| `--commander "Card"` | Picks the commander for a list with no commander section. |
| `--allow-missing` | Imports the deck even if some cards are not in Forge. |

Nothing is dropped silently:
- A card Forge doesn't know is listed with its line number, and the import is refused unless you pass `--allow-missing`.
- Sideboard and maybeboard lines are listed as not imported.

Re-importing the same name replaces the deck, so you can edit the text file and import again.

**2. Play it.**

```bash
scripts/forge.sh
```

This opens Forge's desktop game. Go to **Constructed**, set **Format: Commander**, choose your deck under **Commander Decks**, set the other players to Human or AI, then press **Start**. Forge offers to download card images on first start; that's optional, and cards show as text frames without them.

**Or import inside the game.** In Forge, open **Deck Editor > Commander > Import**, paste the same text, then click **New Deck**. Stock Forge treats `// Saproling production and Fungi` as a comment and leaves those cards in the Commander section, which gave 5 commanders for this list. `patches/forge/0001-*.patch` fixes that, and `setup.sh` applies it, so the importer shows Commander 1 and Main 99.

## Test a deck against precons, inside Forge

```bash
scripts/forge.sh
```

On Forge's home screen, under **How to Play**, click **Commander Bench**. A window opens with three tabs: **Test vs precons**, **Goldfish** and **Tournament**. Closing the window doesn't stop a running test; click the button again to bring it back.

**Test vs precons**
1. **Your deck.** Paste a decklist into the box, or pick one of your saved Forge Commander decks from the list. **Check list** shows the commander, the card count, and every line Forge doesn't know (with its line number). A deck with unknown cards won't run. **Save to Forge decks** saves the list so you can also play it yourself.
2. **Opponents and games.**

   | Setting | Default | Meaning |
   |---|---|---|
   | Pod | 3 players | You + 2 precons, or you + 3 |
   | Games | 20 | Each game has its own seed: it picks the precons, the seating and every shuffle |
   | First seed | 1 | Same seeds = same games, so you can rerun a test exactly |
   | Precons | all 184 | Filter by title, comma-separated, e.g. `2024, [C21], Eldrazi`; **List** shows the matches |
   | Opponent AI | Default | Forge's AI profile for the precons |
   | Games at once | cores − 1 (max 4) | Doesn't change results |
   | Turn limit | 25 rounds | A game with no winner by then ends as "turn limit" (not a win or a loss). So does one with over 1,000 permanents or over 500 actions in one turn (a loop) |
   | Safety limit | 30 min | Stops a stuck game; reported separately. Unlike the turn limit, where it stops a game depends on the machine |

3. **Run games.** Results fill in after each game, with an estimate of the time left. **Stop** ends the run early and keeps the games played so far.
   - Headline: games won out of finished games, the win rate with a 95% range, and the even share for the pod size (25% for 4 players).
   - **Games:** seed, your seat, opponents, result, winner, your turns, how it ended. Double-click a game to read its full play log.
   - **By opponent**, **By turn** (your life, damage you dealt, board power and opponents still alive at the end of your turns 1, 3, 5, 10, 20), **By seat**.
   - **Hard-for-AI cards:** each card in your deck that Forge tags as hard for its AI, and how often it was actually cast or activated.
   - **How it was run:** every assumption, and the cards in your deck that Forge's AI is known to play poorly.
   - **AI plays cards Forge marks as hard for it** (on by default) lets every seat's AI play those cards. Stock Forge only plays them with its Monte Carlo search, which isn't reproducible. See patch 0004 in [research/FORGE_PATCHES.md](../research/FORGE_PATCHES.md). **Forge's full AI search** turns that search on: the AI is stronger but slower, and the same seed no longer replays the same game.
   - Results are saved to `runs/pods-<date>-<time>/` (`result.json` plus logs). **Open results folder** opens it.

A 4-player game takes 20–60 s of computer time here (decks that make many tokens are slower), so 20 games take a few minutes with 3 at once.

**Goldfish.** Your deck against passive opponents who never act, seeded, with five objective runs (damage, mana, cards, interaction, board) and results at the end of your turns 1, 3, 5, 10 and 20. **Compare with** reruns an earlier goldfish run's seeds and library order with the new list and prints the differences per checkpoint. See [What is measured](#what-is-measured).

**Same results everywhere.** A seed replays the same game in the window and on the command line, alone or alongside other games. This is checked by the tests; it needed a fix to Forge (patch 0003 in [research/FORGE_PATCHES.md](../research/FORGE_PATCHES.md)).

## Tournament

The **Tournament** tab (and `scripts/run.sh tournament`) plays four-player pods between many decks, every seat piloted by Forge's AI, and crowns a champion.

1. **Decks.** **Add precons…** adds official precons (all of them, the ones whose title matches a filter, or a seeded random selection of N). **Add a deck…** adds your own list (paste it or pick a saved Forge deck). You need at least 16 decks.
2. **Qualification.** Every combination of four decks plays one game: 16 decks make 1,820 pods, so each deck plays 455 games and meets every other deck 91 times. If the combinations exceed **Most qualification pods** (default 1,820), a balanced sample is played instead. Every deck plays the same number of pods, a combination isn't repeated while unplayed ones remain, and pairs of decks meet as evenly as the greedy draw allows. Seats are assigned so each deck sits in each seat about equally often (seat 1 goes first).
3. **Scoring.** 3 / 2 / 1 / 0 points for 1st / 2nd / 3rd / 4th. Placement order:
   - The winner is 1st.
   - Next come players still in the game (the game was stopped at a limit, or ended with an alternate win), ranked by life total.
   - Then eliminated players, last out first.
   - Players who go out at the same moment, or finish on the same life, share the places they span. For example, two players tied for 2nd/3rd get 1.5 points each.
   - **Limits.** A game with no winner stops at the **Turn limit** (default 25 rounds, 100 game turns), when the battlefield passes 1,000 permanents (a runaway token loop), or after more than 500 spells, abilities and land plays in one turn (a loop). These limits count, so they stop a game at the same point on any machine. In 220 recorded tournament games the busiest turn had 162 actions. A game still running after the **Safety limit** (default 30 minutes of computer time; **Never timeout** switches it off) is stopped as a timeout. That is only a safety net: where it stops a game depends on the machine, and the report lists any game it stopped. For each game stopped by a limit or the safety net, the report and the `note` column of `games.csv` say what its last turn was doing: one card making most of the actions (a loop, for example "loop: Ashnod's Altar made 412 of 501 actions in game turn 31") or a long turn spread over many cards.
4. **Ranking.** Points, then average placement, then win rate, then a seeded lottery.
5. **Semifinals.** The top 16 play in pods A (1, 8, 9, 16), B (2, 7, 10, 15), C (3, 6, 11, 14) and D (4, 5, 12, 13).
   - Each pod plays **Games per playoff pod** games (default 4), with the seats rotating so every deck goes first once.
   - The pod winner has the most points, then the most wins, then the best average placement, then the higher seed.
6. **Grand final.** The four pod winners play under the same rules.

Results:
- **Standings:** points, games, average placement, win rate and the share of 1st/2nd/3rd/4th finishes per deck, plus how far each deck got.
- **Semifinals & final:** each game with its placements.
- **Watch live:** the games being played right now (see below).
- **Games:** every game, with its seed and seats. Double-click a game (or **Watch replay**) to watch it; **Read log** opens its play log.
- **Report:** the full text report, how it was run, and its limitations.

### Quick match and Monte Carlo per deck

**Quick match (2–4 selected)** plays one game between the decks selected in the list (Ctrl-click to select several), with the tab's seed, AI profile, turn limit and safety limit, and shows it live in its own window.
- **Mirror match:** select a deck and click **Duplicate selected**: the copy is named "… (2)" and plays as a separate deck.
- **Who goes first:** chosen in the confirmation dialog; that deck takes seat 1 and the first turn, the others follow in list order.
- **Limits** (in the dialog):
  - **No turn limit** removes the turn limit for this game.
  - **Stop runaway games** (on by default) keeps the board limit (1,000 permanents) and the loop limit (500 actions in one turn). Switched off, a runaway game ends only with **Stop match** or the safety limit.
  - **Never timeout** (next to the safety limit, also for tournaments) switches off the wall-clock safety net. **Stop match**, closing the window and the counted limits still end a game.
- **Results:** the window shows the winner (or how the game ended), the game turns and the time. `runs/match-<date>-<time>/` keeps `config.json` (all settings, including each deck's Monte Carlo setting), `game.json` and the play log. **Open results folder** opens it.

**Set Monte Carlo…** sets Forge's Monte Carlo search for the selected decks: **On**, **Off** or **Follow default** (the **Default Monte Carlo** box). The list shows each deck's setting (`[MC ON]`, `[MC OFF]`, "(default)"). It works for tournaments too.
- The setting belongs to the deck, not the seat: it moves with the deck as seats rotate, and is saved in the run's settings, so **Resume…**, **Open…** and replays keep it. Settings saved before it existed read as "Follow default".
- It switches Monte Carlo in that player's own AI controller. Every other AI improvement (the deterministic plays, combo plans and valuation fixes listed under [AI settings](#ai-settings)) applies to every player either way. With Monte Carlo off, the plays that stand in for it (madness outlets, the Affinity cast order, sideboarding) follow that player's setting, not the game's (patch 0053).
- The rollouts of a Monte Carlo decision play in a copy of the game, where every player is plain Forge AI with Monte Carlo off, as in stock Forge.
- When any deck has Monte Carlo on, each game in `game.json` / `result.json` records `monteCarlo`: per seat, the setting as that player's controller read it in the game.
- Monte Carlo's budget is wall-clock time: a game with it on can't be replayed exactly from its seed, and the report says so.

### Watching games

![Replay of a qualification pod](img/watch-replay.png)

Every game can be watched on a board view:
- Each seat shows its deck, life (big; red at 10 or less, **OUT** once eliminated), cards in hand, library, graveyard, exile, poison and the most commander damage taken. Hover over the hand count to see the cards.
- Each seat's board lists creatures with power/toughness and counters, grouped when identical (e.g. "6× Devil Token 6/6"). Tapped and attacking creatures are marked, the commander is starred, and other permanents and lands are listed below.
- The side panel shows the stack, a running log of what happened, and a chart of each seat's life at the start of every turn (hover for values).

There are two ways to watch:
- **Watch live** shows a game while the tournament is playing it. Pick one of the running games or tick **Follow the newest game**: when the game you watch ends, its result stays up for a few seconds, then the view moves on. **Open in its own window** gives a larger view, and you can open several. Live games are not slowed down for you (a four-player game takes 20–60 s), and watching never changes them.
- **Watch replay** (Games tab) plays a finished game again from its seed, at **Slow**, **Normal**, **Fast** or **Full speed**, with **Pause**. Games are deterministic, so the replay is the recorded game. When it ends, the banner says whether it matched the recording (same end, winner, turn count and placements). It should always match; a mismatch means the game is not reproducible on this machine, for example because Forge or the bench changed since the run.

**Open…** loads a saved tournament (any `runs/tournament-*` folder) to browse its results and replay its games. It also puts that tournament's decks and settings back in the form, so you can run it again.

Everything is saved to `runs/tournament-<date>-<time>/`: `result.json`, `standings.csv`, `games.csv` (one row per seat per game), `report.txt` and `logs/`.

**Stop** keeps the finished games. **Resume…** continues from that folder and replays nothing.

Every game's seed is recorded:
- Qualification pod *i*: base seed + *i*.
- Semifinal pod *p*, game *g*: base + 10,000,000 + 1000*p* + *g*.
- Final game *g*: base + 20,000,000 + *g*.

Every game can be replayed exactly, and running more games at once doesn't change any result. Both are checked by the tests, including that a watched, paused replay ends exactly like the recorded game.

Time: a four-player game usually takes 10–90 s (median 27 s in the run below), so the full 16-deck tournament (1,840 games) takes most of a day on 4 cores. A sampled tournament with 200 qualification pods (220 games) took 52 minutes with `--threads 4` (before patch 0006). A free thread takes the remaining game predicted to take longest, from how long its decks' finished games took: a long game started last would otherwise leave the other threads idle while it finishes. Replaying that tournament's recorded game times, this ordering cuts qualification from 2,878 s to 2,558 s, within 0.5% of knowing every time in advance; the order changes no result. The tab shows the pod count and a rough time estimate before you start. Lower **Most qualification pods** for a quicker, sampled tournament; the report then says it was sampled.

```bash
scripts/run.sh tournament --precons 15 --lists decks/ghave-saprolings.txt --threads 4
```

`--precons all|N|filter,...`, `--lists` (files or a folder of `.txt` lists), `--pods`, `--playoff-games`, `--seed`, `--rounds`, `--threads`, `--config tournament.json`, `--resume RUN_DIR`.

### Results of a real run

[research/TOURNAMENT_RESULTS.md](../research/TOURNAMENT_RESULTS.md) has the results of one real tournament: the Ghave deck and 15 precons, 200 qualification pods, 4 games per playoff pod, seed 1. **First Flight [SCD] [2022]** was champion, winning 3 of the 4 final games, and **Enhanced Evolution [C20] [2020]** topped qualification. Ghave qualified 14th of 16, won its semifinal pod with 3 wins in 4 games, and finished 4th. The page has the standings, every playoff game, the two games that ended without a winner, a comparison with an earlier run of the same tournament, and the limits of a 50-game sample. The run's own report and CSVs are in [research/results/tournament-ghave-v2/](../research/results/tournament-ghave-v2/); its settings and decklists are in [`bench/tournament-ghave.json`](../bench/tournament-ghave.json), so it can be run again.

## Benchmark from the command line

```bash
scripts/run.sh pods --deck decks/ghave-saprolings.txt --trials 20 --opponents 3
```

```bash
scripts/run.sh goldfish --deck decks/ghave-saprolings.txt --trials 10 --threads 4
```

These print a summary and write results to `runs/`. See [Command line](#command-line) for all commands.

To check the setup:

```bash
scripts/run.sh proof
```

```bash
scripts/test.sh
```

- **`proof`** (about 30 s) boots Forge headless, imports a decklist and reports an unsupported card, plays a seeded game against 3 passive opponents, and replays it to show the result is identical.
- **`test.sh`** runs the JUnit tests (about a minute; two more are opt-in), including real Forge games, all three import paths, a check that games running side by side play exactly as they do alone, a small tournament, a check that cancelled and timed-out games leave nothing behind, and rules checks for the combat and cost shortcuts of the speed patches. A test still running after 4 minutes dumps every thread to `engine/target/thread-dumps`. The two opt-in checks:
  - `mvn -f engine/pom.xml test -Dtest=InterruptionStressTest -Dbench.stress=30` cancels and times out games at random for 30 rounds, then checks that no game thread is left and that a later game still plays identically.
  - `mvn -f engine/pom.xml test -Dtest=LargeBoardPerfTest -Dbench.perf=true` (about two minutes) times attack and block decisions on 516-permanent boards and fails on a large slowdown; the times are written to `engine/target/perf/large-boards.tsv`.

See [research/FORGE_EVALUATION.md](../research/FORGE_EVALUATION.md) for what was evaluated and what is reused from Forge.

## Command line

All file paths are relative to where you run the command. Results go to `runs/<id>/` by default.

| What | Command |
|---|---|
| Import a decklist into Forge | `scripts/run.sh import --deck mydeck.txt` (or `scripts/import-deck.sh`) |
| Open Forge's desktop game | `scripts/forge.sh` |
| Check a decklist | `scripts/run.sh check --deck decks/arcane-maelstrom-precon.txt` |
| Goldfish run (text summary, then `result.json`, `result.csv`, gzipped logs) | `scripts/run.sh goldfish --deck decks/arcane-maelstrom-precon.txt --trials 100 --threads 4 --out runs/stock` |
| Revision of a previous run | `scripts/run.sh goldfish --deck decks/arcane-maelstrom-v2.txt --align-to runs/stock --threads 4 --out runs/v2` |
| Compare (prints a table, writes CSV) | `scripts/run.sh compare --a runs/stock --b runs/v2 --out runs/stock-vs-v2.csv` |
| Precon pods | `scripts/run.sh pods --deck decks/arcane-maelstrom-precon.txt --trials 100 --opponents 2` (`--config pod.json` for every `PodConfig` field: `threads`, `maxRounds`, `poolFilter`, `opponentProfile`…) |
| One game between 2–4 decks (Quick Match); a title given twice is a mirror | `scripts/run.sh match --precons "First Flight [SCD] [2022],Grand Larceny [OTC] [2024]" --mc on,off --seed 1` (`--lists FILE,...`, `--first SEAT`, `--default-mc`, `--profile`, `--ai stock` for stock Forge heuristics, and the limits below). Writes `config.json`, `game.json`, `summary.txt` (seats, Monte Carlo per seat as the controllers read it, each player's decision time, result, rollouts and Monte Carlo statistics) |
| Monte Carlo that replays (`match`, and `aiSearchRollouts` / `aiSearchSelective` in a tournament's config file) | `--mc-rollouts 24`: a budget of 24 rollouts a decision instead of 1.5 s, so the same seed gives the same game on any machine (but a decision then has no time limit). `--mc-selective` (prototype): rollouts only for decisions with a reason to look deeper; see [research/SELECTIVE_MONTE_CARLO.md](../research/SELECTIVE_MONTE_CARLO.md) |
| Game limits for `tournament` and `match` | `--rounds 25`, `--timeout-min 30`, `--max-permanents 1000`, `--max-actions 500`; `0` switches one off (see [research/GAME_LIMITS.md](../research/GAME_LIMITS.md)) |
| Speed benchmark (replays fixed tournament games; times and exactness) | `scripts/run.sh speed --baseline runs/speed-before` (see [research/FORGE_PATCHES.md](../research/FORGE_PATCHES.md#speed)) |
| Board-size scaling (times rules and AI operations on 10 to 1,000 permanents) | `scripts/run.sh scale --sizes 10,100,1000 --out runs/scale` (`--board tokens|mixed|pumps|triggers|lure` changes the filler creatures) (results: [research/FORGE_EVALUATION.md](../research/FORGE_EVALUATION.md#scaling-with-board-size)) |

Other goldfish options: `--seed`, `--opponents 2|3`, `--objectives damage,mana`, `--switch 1,5`, `--checkpoints 1,3,5,10,20`, `--verify 3`, `--remove-unsupported`, `--config file.json` (all fields of `GoldfishConfig`, including test fixtures).

## What is measured

Each objective is a **separate game** from the same opening hand and library order, so a card gets credit in every run where it helps, but never twice for one action.

| Run | Reported (per checkpoint, cumulative where it accumulates) |
|---|---|
| Player damage | unblocked combat + direct damage to opponents (split), damage to the most-damaged opponent, non-damage life loss, poison |
| Usable mana | unrestricted mana from repeatable sources; **restricted** mana, **cost reduction** and **one-shot** sources (Treasure etc.) listed separately; lands |
| Cards | cards drawn **beyond** the normal draw; total draws; other access listed separately (tutored to hand, cast from exile/library/graveyard, graveyard to hand) |
| Interaction | opposing creatures removed, noncreature permanents removed, permanents disabled (can't attack or block / doesn't untap), permanents stolen, cards opponents discarded; resource denial (lands removed, cards milled) kept separate |
| Board | creature count, total power, total toughness (separately) |

**Statistics:**
- Per checkpoint: median, p10/p25/p75/p90, mean, min and max over trials.
- Per-interval increments for cumulative metrics.
- % of trials meeting a threshold.

**Best found, not optimal.** For each seed and objective, the pilot plays Forge's AI plan until turn *k*, then steers toward the objective. Steering rates the legal plays from their Forge scripts, verifies the top 3 in a simulated copy of the game, and plays the best verified gain. Several values of *k* are tried, and each checkpoint reports the best value over them. This is a bounded heuristic search, so every value is labelled "best found".

**Finite vs unbounded.**
- A pinger is finite repeatable output (one ping per untap).
- A loop is **demonstrated** when the same position (board, counters, hand, mana pool) recurs within a turn with more output each time, at least 3 times. Such runs are flagged; activations are capped (default 60 per turn) and only the capped part is counted.
- The test suite covers both cases:
  - Prodigal Sorcerer + Basilisk Collar gets damage credit in the damage run and removal credit in the interaction run, with zero player damage in the interaction run.
  - Walking Ballista + Heliod + Collar is flagged as an unbounded loop.

**Labelled assumptions.** Every result and export lists them in full. The main ones:
- Opponents never take actions and cannot lose.
- Forced opponent choices (which card to discard) are made by Forge's AI.
- Inert 2/2 creatures, an artifact and an enchantment are given to each opponent in the interaction run only, so removal has targets.
- The pilot always goes first.
- Usable mana excludes abilities that themselves cost mana (filters, Cabal Coffers) and rituals.


## AI settings

**In Forge's own games** (playing against the AI from Forge's menus, quest, Adventure), the same improvements, except resource engines and deck knowledge, are on with **Preferences → AI: Improved Heuristics** (on by default; patch 0054). Off gives stock Forge's AI. Details: [research/INTERACTIVE_AI.md](../research/INTERACTIVE_AI.md).

Every seat is played by Forge's AI, with these additions (all on by default; each can be turned off on the command line, for example `JAVA_OPTS="-Dbench.engines=false" scripts/run.sh ...`):

| Setting | What it does | Turn off with |
|---|---|---|
| Resource engines | The AI spots repeatable engines on its board (Ghave + Ashnod's Altar + Doubling Season, a sacrifice drain) and runs them: to win when there's an outlet, for mana a spell in hand needs, or a few rounds to grow the board | `-Dbench.engines=false` |
| Combo-aware removal | Removal and counterspells go first to pieces of an opponent's combo, weighted by what the combo does (a win over a mana loop over a resource loop) | `-Dbench.comboTargeting=false` |
| Deck knowledge | Every seat knows the combos each deck in the game can make, from the decklists, Forge's combo list and, if present, a local Commander Spellbook snapshot (`scripts/spellbook-snapshot.py`; not committed) | `-Dbench.deckKnowledge=false` |
| Board wipes with several opponents | A wipe is judged against every opponent: cast when the opponent who loses the most, and all of them together, lose more than the AI (Forge looks at one opponent, picked by life or turn order) | `-Dbench.multiplayerWipes=false` |
| Tokens as sacrifice fodder | A "sacrifice a creature/artifact" cost can be paid with a small token or a Treasure-like token, so cards like Deadly Dispute or Stronghold Assassin get used. A card the deck paid for is never fodder | `-Dbench.tokenFodder=false` |
| Optional parts don't block a spell | A part of a spell the AI could decline anyway (proliferate, "you may") no longer stops it from casting the spell when that part has nothing to do, such as Tezzeret's Gambit with no counters around | `-Dbench.optionalSubs=false` |
| X paid in life | A spell whose X is paid in life, such as Fire Covenant, is cast with an X the AI can afford, paying only what its targets need, instead of never | `-Dbench.lifeX=false` |
| Harmless enters triggers | A creature is no longer kept in hand because its enters ability has nothing useful to do, when that ability allows no targets or only helps the AI's own creatures (Deepglow Skate, Gatta and Luzzu) | `-Dbench.harmlessEtb=false` |
| Repeated modes | A "choose three, the same mode may be chosen more than once" spell such as Fiery Confluence is cast by repeating its good modes (2 damage to each opponent, a token), instead of waiting for three different good ones | `-Dbench.repeatModes=false` |
| Madness | A madness deck uses its discard outlets to cast madness cards cheaply in its main phase (Anje Falkenrath discarding Alchemist's Greeting), instead of paying full price | `-Dbench.madnessPlays=false` |
| Free triggers | A free "venture into the dungeon" trigger is taken, and a creature is no longer kept in hand because its enters ability (tokens, a library search, animating its own artifacts) has nothing to do right now (Radiant Solar, Threefold Thunderhulk, Tower Winder) | `-Dbench.freeTriggers=false` |
| Shared draws | "You and target opponent each draw" is used when the AI comes out ahead: it draws more, or as many with several opponents (Loran of the Third Path, Sphinx of Enlightenment) | `-Dbench.sharedDraw=false` |
| "Up to" targets | An effect that may have no target no longer stops the AI using the card when there is nothing worth targeting: Seven of Nine loots, Communal Brewing is cast, a fight aura doesn't fight a bigger creature | `-Dbench.upToTargets=false` |
| Attach to what it made | An Aura or Equipment that manifests, cloaks or makes a creature and attaches itself to it is cast (Cloudform, Cryptic Coat, Killer's Mask) | `-Dbench.attachCreated=false` |
| Lands for landfall | With a landfall card in play (Omnath, Lotus Cobra, The Necrobloom), a fetchland is played before a basic, for a second trigger | `-Dbench.landfallLands=false` |
| Attack an open opponent | When attacking the preferred opponent is bad, the AI attacks an opponent with no blockers instead of no one. Changes many games | `-Dbench.openDefender=false` |
| Thresholds | Maze's End is activated for the tenth Gate; the last instant or sorcery a Case's end-step count needs is cast now | `-Dbench.thresholds=false` |
| Tap ability or attack | A creature stays home when its tap ability is worth at least the damage it would deal (Seven of Nine loots) | `-Dbench.tapAbilityValue=false` |
| Targets for the AI's triggers | Willbreaker: harmless targeted abilities steal opposing creatures. Eriette: Auras go on opposing permanents. A face-down creature is not turned up for a trigger with no target | `-Dbench.triggerTargets=false` |
| Costs with a benefit | A tap that sets off a trigger worth having is used (Relic of Legends taps Kilo to proliferate; with Freed from the Real, round after round). A Clue taps for Jaheira's mana before it is sacrificed. Token abilities count their tokens; a creature held back for an ability that then went unused attacks again | `-Dbench.costBenefits=false` |
| Tap a blocker before combat | On its own turn the AI taps an opponent's only blocker with a reusable tapper, then attacks that opponent | `-Dbench.sequencing=false` |
| Engine coverage | Abilities with a part Forge had no logic for are no longer refused whole (Alaundo the Seer, whose ability removes time counters from cards in exile) | `-Dbench.engineCoverage=false` |
| Combo pieces from the deck | A tutor fetches the card that completes one of the deck's own combos (Fabricate fetches Basilisk Collar for Goblin Sharpshooter), and that card is cast once it can be paid for | `-Dbench.comboPieces=false` |
| Damage at any opponent's creatures | Damage abilities consider every opponent's creatures, not only those of the opponent with the least life | `-Dbench.damageAnyOpponent=false` |
| AI plays cards Forge marks as hard for it | See [Test a deck against precons](#test-a-deck-against-precons-inside-forge) | the checkbox, or `aiPlaysFlaggedCards` in a config |

With the first twenty-four off, games play exactly as they did before these were added. How they were built and measured: [research/AI_COMPETENCY.md](../research/AI_COMPETENCY.md).

## How long things take

Forge's rules engine is the bottleneck: the bigger the board, the slower the game. Measured on 4 cores:

Forge's rules engine is the bottleneck: per-game cost grows with board size. Measured on 4 cores:

| Run | Wall time |
|---|---|
| Arcane Maelstrom, 6 trials × 5 objectives × 2 variants to turn 10 (60 games) | 1.9–2.2 min |
| Blood Rites (token-heavy), 1 trial × 5 objectives × 3 variants to turn 20 (15 games) | ~2 min |
| Precon pods, 4 full games (3-player pods) | ~50 s |
| Precon pods, Ghave (tokens) in 4-player pods | 20–60 s per game; 2 games in 38 s with 3 at once |

A Standard run (100 trials, 2 variants, to turn 20) is about 1,000 games, roughly **1–3 hours on 4 cores**. Use 10 trials while iterating and 100 for the comparison you keep. Results are identical whatever the number of games at once.

The speed work behind these numbers is in [research/FORGE_PATCHES.md](../research/FORGE_PATCHES.md#speed).
