# Commander Bench

Playtest and benchmark Magic: The Gathering Commander decks with the open-source [Forge](https://github.com/Card-Forge/forge) game (GPL-3.0, ~34,000 cards).

- **Playtest:** paste a plain-text decklist, then play it in Forge's desktop game.
- **Test it inside the game:** Forge's home screen has a **Commander Bench** button. Paste a decklist, press **Run games**, and watch how it does against official Commander precons, game by game. A goldfish tab shows when the deck's engines come online. These are results against Forge's AI, not real-table win rates.

There is no server and no browser: everything runs inside Forge's desktop game or from the command line.

Everything runs on your machine in Java. Nothing runs in Google AI Studio and no LLM is involved. Forge's crash reporter (Sentry) stays switched off, so nothing is sent anywhere.

## Setup (once)

Requirements: git, JDK 17+ (21 recommended), Maven 3.8+, about 3 GB of disk, 8 GB RAM. On Windows, run the scripts from Git Bash.

```bash
scripts/setup.sh
```

This clones Forge at a pinned commit into `vendor/forge`, applies the patches in `patches/forge/` (see [Changes to Forge](#changes-to-forge)), and builds Forge and this project. The first run takes about 5–10 minutes; later runs take seconds.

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
   - **AI plays cards Forge marks as hard for it** (on by default) lets every seat's AI play those cards. Stock Forge only plays them with its Monte Carlo search, which isn't reproducible. See patch 0004 below. **Forge's full AI search** turns that search on: the AI is stronger but slower, and the same seed no longer replays the same game.
   - Results are saved to `runs/pods-<date>-<time>/` (`result.json` plus logs). **Open results folder** opens it.

A 4-player game takes 20–60 s of computer time here (decks that make many tokens are slower), so 20 games take a few minutes with 3 at once.

**Goldfish.** Your deck against passive opponents who never act, seeded, with five objective runs (damage, mana, cards, interaction, board) and results at the end of your turns 1, 3, 5, 10 and 20. **Compare with** reruns an earlier goldfish run's seeds and library order with the new list and prints the differences per checkpoint. See [What is measured](#what-is-measured).

**Same results everywhere.** A seed replays the same game in the window and on the command line, alone or alongside other games. This is checked by the tests; it needed a fix to Forge (patch 0003 below).

## Tournament

The **Tournament** tab (and `scripts/run.sh tournament`) plays four-player pods between many decks, every seat piloted by Forge's AI, and crowns a champion.

1. **Decks.** **Add precons…** adds official precons (all of them, the ones whose title matches a filter, or a seeded random selection of N). **Add a deck…** adds your own list (paste it or pick a saved Forge deck). You need at least 16 decks.
2. **Qualification.** Every combination of four decks plays one game: 16 decks make 1,820 pods, so each deck plays 455 games and meets every other deck 91 times. If the combinations exceed **Most qualification pods** (default 1,820), a balanced sample is played instead. Every deck plays the same number of pods, a combination isn't repeated while unplayed ones remain, and pairs of decks meet as evenly as the greedy draw allows. Seats are assigned so each deck sits in each seat about equally often (seat 1 goes first).
3. **Scoring.** 3 / 2 / 1 / 0 points for 1st / 2nd / 3rd / 4th. Placement order:
   - The winner is 1st.
   - Next come players still in the game (the game was stopped at a limit, or ended with an alternate win), ranked by life total.
   - Then eliminated players, last out first.
   - Players who go out at the same moment, or finish on the same life, share the places they span. For example, two players tied for 2nd/3rd get 1.5 points each.
   - **Limits.** A game with no winner stops at the **Turn limit** (default 25 rounds, 100 game turns), when the battlefield passes 1,000 permanents (a runaway token loop), or after more than 500 spells, abilities and land plays in one turn (a loop). These limits count, so they stop a game at the same point on any machine. In 220 recorded tournament games the busiest turn had 162 actions. A game still running after the **Safety limit** (default 30 minutes of computer time) is stopped as a timeout. That is only a safety net: where it stops a game depends on the machine, and the report lists any game it stopped. For each game stopped by a limit or the safety net, the report and the `note` column of `games.csv` say what its last turn was doing: one card making most of the actions (a loop, for example "loop: Ashnod's Altar made 412 of 501 actions in game turn 31") or a long turn spread over many cards.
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

### Watching games

![Replay of a qualification pod](docs/img/watch-replay.png)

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

[docs/TOURNAMENT_RESULTS.md](docs/TOURNAMENT_RESULTS.md) has the results of one real tournament: the Ghave deck and 15 precons, 200 qualification pods, 4 games per playoff pod, seed 1. **First Flight [SCD] [2022]** was champion, winning 3 of the 4 final games, and **Enhanced Evolution [C20] [2020]** topped qualification. Ghave qualified 14th of 16, won its semifinal pod with 3 wins in 4 games, and finished 4th. The page has the standings, every playoff game, the two games that ended without a winner, a comparison with an earlier run of the same tournament, and the limits of a 50-game sample. The run's own report and CSVs are in [docs/results/tournament-ghave-v2/](docs/results/tournament-ghave-v2/), with its config so it can be run again.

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
- **`test.sh`** runs 24 JUnit tests (two more are opt-in), including real Forge games, all three import paths, a check that games running side by side play exactly as they do alone, a small tournament, a check that cancelled and timed-out games leave nothing behind, and rules checks for the combat and cost shortcuts of the speed patches. A test still running after 4 minutes dumps every thread to `engine/target/thread-dumps`. The two opt-in checks:
  - `mvn -f engine/pom.xml test -Dtest=InterruptionStressTest -Dbench.stress=30` cancels and times out games at random for 30 rounds, then checks that no game thread is left and that a later game still plays identically.
  - `mvn -f engine/pom.xml test -Dtest=LargeBoardPerfTest -Dbench.perf=true` (about two minutes) times attack and block decisions on 516-permanent boards and fails on a large slowdown; the times are written to `engine/target/perf/large-boards.tsv`.

See [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md) for what was evaluated and what is reused from Forge.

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

| Speed benchmark (replays fixed tournament games; times and exactness) | `scripts/run.sh speed --baseline runs/speed-before` (see [Runtime](#runtime)) |
| Board-size scaling (times rules and AI operations on 10 to 1,000 permanents) | `scripts/run.sh scale --sizes 10,100,1000 --out runs/scale` (`--board tokens|mixed|pumps|triggers|lure` changes the filler creatures) (results: [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#scaling-with-board-size)) |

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

## Runtime

Forge's rules engine is the bottleneck: per-game cost grows with board size. Measured on 4 cores:

| Run | Wall time |
|---|---|
| Arcane Maelstrom, 6 trials × 5 objectives × 2 variants to turn 10 (60 games) | 1.9–2.2 min |
| Blood Rites (token-heavy), 1 trial × 5 objectives × 3 variants to turn 20 (15 games) | ~2 min |
| Precon pods, 4 full games (3-player pods) | ~50 s |
| Precon pods, Ghave (tokens) in 4-player pods | 20–60 s per game; 2 games in 38 s with 3 at once |

The launch scripts use the Parallel garbage collector, which made the same games about 6% faster with identical results. They also let the JIT compile Forge's largest methods (`-XX:-DontCompileHugeMethods`): the card-property check behind every rules query is twice the JVM's default size limit and otherwise runs in the interpreter all game. That flag alone made the speed suite 15% faster with identical results. Patch 0005 makes the AI's most repeated rules checks cheaper: 35% less time on 20 of the slowest tournament games. Patch 0006 indexes rules queries and caches the AI's blocking values: the speed suite below took 37–38% less time again, with every game playing the same. Patch 0007 skips more scans for rules no card in the game has: 17–18% less again, every game the same. Patch 0008 caches each card's trigger list: 3–4% less again, every game the same. AI decisions are over half of game time; see [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#where-the-time-goes-profiled) for the profile and what was tried.

**Speed benchmark.** `scripts/run.sh speed` replays a fixed suite of 22 games from the tournament run ([`bench/speed-suite.json`](bench/speed-suite.json)): 10 ordinary games from the middle of the time distribution, 8 expensive ones (90th–98th percentile) and 4 pathological ones (the slowest finished games and the action-limit loop). It prints the median, 90th, 95th and 99th percentile, worst and total seconds per group, and writes `speed.json` with a SHA-256 hash of every game's log. With `--baseline RUN_DIR` (or afterwards, `scripts/run.sh speed-compare --a BEFORE --b AFTER`) it reports how many games played exactly the same, and the change in time for the games that ended the same way. A change to Forge that keeps every log identical is exact; anything else changes games. [`bench/speed-suite-marathon.json`](bench/speed-suite-marathon.json) holds the one tournament game that ran into the 30-minute safety net. For a quick screen, [`bench/speed-suite-quick.json`](bench/speed-suite-quick.json) holds 5 of the 22 games (2 pathological, 1 expensive, 2 ordinary), about 28% of the suite's time: `scripts/run.sh speed --suite bench/speed-suite-quick.json`. Over the seven earlier before/after comparisons of Forge changes, its total time changed within 1.1 percentage points of the full suite's. It includes both games that showed the differences in play described in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#third-round-indexes-and-caches-patch-0006). The subset was chosen to fit those comparisons, so use it to screen changes and the full suite to measure them. To screen a change to Forge without rebuilding it, compile the changed files against Forge's jar into a folder and run `scripts/ab.sh FOLDER`. It plays the quick suite with the current build and with the folder's classes ahead of the jar at the same time, so both see the same machine load, then compares them. For changes that alter games (different AI decisions or random draws), [`bench/speed-suite-tournament.json`](bench/speed-suite-tournament.json) holds all 200 qualification games of the tournament, longest first: about 11 minutes at four games at once. A build plays every game the same each time, so record its baseline once (`scripts/run.sh speed --suite bench/speed-suite-tournament.json --out runs/tsuite-base`) and give each variant `--baseline runs/tsuite-base`. When games differ, the comparison adds their outcomes:

- same winner, and same winner and length;
- each deck's points and wins before and after;
- a paired permutation test of the change in deck points;
- a sign-flip test of game length;
- wins by seat.

Its time comparison is with a run made at another time, so a slow stretch on the machine shows up as a slowdown. To measure a speed difference of a few percent, play the baseline and the variant at the same time with two threads each.

Timing on a shared cloud machine is noisy: two runs of the same build, one after the other, differed by 10% here, with every game faster in the second. To compare two builds, run them at the same time with half the threads each, so both see the same machine. `BENCH_EXTRA_CP=DIR scripts/run.sh ...` puts compiled classes ahead of Forge's jar, to try a change to Forge without rebuilding it. The report also gives the AI's time per decision (declaring attackers, declaring blockers, choosing a spell), with percentiles. With `JAVA_OPTS="-Dbench.rngTrace=true"`, each game log gets a `*.rng.gz` file beside it that records the number of random draws made by each line. If two runs of the same build differ, the first line where those numbers differ shows where play parted. This has happened in 2 of about 60 runs; see [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#determinism-two-runs-out-of-sixty-played-three-games-differently).

A Standard run (100 trials, 2 variants, to turn 20) is about 1,000 games, roughly **1–3 hours on 4 cores**. Use 10 trials while iterating and 100 for the comparison you keep. Results are identical whatever the number of games at once.

## Changes to Forge

Forge's rules are not changed. `setup.sh` applies five small patches from `patches/forge/`; only 0004 changes AI decisions, and the bench can switch that change off:

| Patch | What it does |
|---|---|
| `0001` deck importer | In Forge's own **Deck Editor > Import**, a `// Category` heading after `// Commander` starts the main deck. Before, the next legendary creatures stayed in the Commander section (5 commanders for the Ghave list). |
| `0002` home-screen button | Adds the **Commander Bench** button. It only appears when the bench is on the classpath, as with `scripts/forge.sh`. |
| `0003` per-game state | Forge numbered spell abilities, triggers and effects with counters shared by every game in the program, compared abilities by those numbers, and kept one AI cache that every AI decision cleared. Games running side by side therefore changed each other's play, so the same seed gave different games in the window (3 at once) and on the command line (1 at a time). Each game now gets its own numbering and AI cache. |
| `0004` AI plays hard cards | Forge tags 2,423 card scripts `AI:RemoveDeck:All` ("the AI plays this poorly"). With Forge's Monte Carlo search off, which reproducible runs need, its AI dropped **every** play of those cards, for every seat. In the Ghave deck that meant the commander was never cast, and Saproling Burst, Nemata and Beast Within were never used. Now the heuristic AI plays them when **AI plays cards Forge marks as hard for it** is on (the default). The patch also fixes Ghave-style costs ("remove a +1/+1 counter from a creature you control"): the AI refused any such cost on a creature other than the source. Now it takes the counter from the creature that can best spare it and never kills a creature to pay. |
| `0005` faster rules checks | Four checks the AI runs many times per decision did far more work than their answers needed: matching a card property against a 266-branch chain of string comparisons, walking every static ability in play to see whether one creature can block another, and copying cards to list ways of playing them that can never apply (a land already on the battlefield, an opponent's graveyard card without a permission such as Gonti's). The answers are the same, and 20 of the slowest tournament games took 35% less time. Two of the skipped copies took game timestamps, so games recorded before 0005 can play out differently from the same seed. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#second-profile-the-slowest-games). |
| `0006` indexes and caches | The game keeps an index of which static-ability modes and replacement event types its cards have, so a rules query about something no card does (most of them, most of the time) answers at once instead of scanning every card in play. The AI's gang-block search computes each blocker's values once per attacker instead of once per pair of blockers. And the AI's check of creatures that must attack ran on a thread pool, so the order of attackers depended on thread timing; it now runs in order. Every speed-suite game played byte-identically, and the suite took 37–38% less time (the slowest game 494–539 s → 107 s). Games recorded with an earlier build can differ where that attack order mattered. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#third-round-indexes-and-caches-patch-0006). |
| `0007` skip scans for absent rules | More rules queries now return at once when no card in the game has the rule asked about: damage, destroy and untap replacements before any shield or stun counter has appeared, "can't be blocked except by" abilities when every one in the game is the self-only kind such as flying, and damage prevention when nothing prevents damage. Ten more static-ability loops are rewritten as in 0006. Every speed-suite game played byte-identically, and the suite took 17–18% less time than with 0006 (the slowest game 206–208 s → 139–141 s). Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#fourth-round-rules-no-card-has-patch-0007). |
| `0008` cached trigger lists | Each card's list of triggers is kept and reused while nothing it is built from has changed, as 0005 does for static abilities; before, it was rebuilt on every call, and the AI's combat prediction asks for the triggers of every card in play for each pair of creatures it considers. Every speed-suite game played byte-identically, and the suite took 3.0–3.7% less time than with 0007. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#fifth-round-cached-trigger-lists-patch-0008). |
| `0009` reuse pairwise combat answers | When the AI chooses attackers it predicts the opponents' next attacks once per creature it considers, on the same board. Answers to "can this blocker destroy that attacker?" and the reverse are now kept across those predictions (only answers whose computation drew no random number and took no game id), and three scans inside them are skipped when they can't find anything. Choosing attackers on a 508-permanent board: 160 s → 34 s, growth N^3.6 → N^3.0. The quick suite played identically and took 4% less time. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#seventh-round-attack-selection-patch-0009). |
| `0010` memo combat triggers and first strike | While choosing attackers, combat triggers are collected once per decision instead of once per prediction, "does this creature deal first-strike damage?" is reused like the pairwise answers, and two more per-card scans are skipped when they can't matter. Choosing attackers on a 508-permanent board: 34 s → 21 s; the quick suite played identically, time within noise. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#eighth-round-combat-triggers-and-first-strike-patch-0010). |
| `0011` one-pass lure keyword check | Deciding which creatures can block which attackers searched each attacker's keywords five times for lure effects ("must be blocked if able" and similar). One pass now rules them out for attackers that have none. Choosing attackers on a 508-permanent board: 23 s → 15 s; the quick suite played identically and took 2.5% less time. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#ninth-round-one-pass-for-lure-keywords-patch-0011). |
| `0012` memo useful creatures and attacker bonus | Two more questions the block prediction asked over and over on an unchanged board ("how many useful creatures does this player have?" and "what pump could this unblocked attacker get?") are kept while the AI chooses attackers, under the same no-random-number, no-id rule. Choosing attackers: about 15–30% less time on 258–508-permanent boards, no slowdown on small ones; the quick suite played identically, time within noise. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#tenth-round-two-more-answers-kept-while-choosing-attackers-patch-0012). |
| `0013` replay harmless mana-reservation rolls | The mana AI rolls, for every mana source in every cost check, whether the source is held for a later spell, even when no spell is planned and the roll can't change the answer. Those rolls kept the attack-choice reuse from keeping cost-dependent answers. It now keeps them and replays the same rolls on reuse, so the random stream is unchanged. On a board full of keyword pumps, choosing attackers at 258 permanents: 106 s → 11 s; the quick suite played identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#eleventh-round-rolls-that-cant-change-the-answer-patch-0013). |
| `0014` list damage-prevention sources once | While the AI predicts combats on an unchanged board, the cards that can prevent damage are listed once instead of scanning every card in the game for each damage prediction. Choosing attackers on a 508-permanent board of varied creatures: 26 s → 21 s; the quick suite played identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#twelfth-round-damage-prevention-sources-listed-once-patch-0014). |
| `0015` visit replacement holders only | While the AI predicts combats on an unchanged board, a replacement check (other than for zone changes) visits only the cards that have an effect of that kind, not every card in the game. Choosing attackers on a varied board: 13% less time at 258 permanents, 20% at 508; the quick suite played identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#thirteenth-round-replacement-checks-visit-only-cards-that-could-replace-patch-0015). |
| `0016` reuse life-in-danger answers | "Is my life in danger in this combat?" is kept while the AI chooses attackers, keyed by the whole combat including blocks. Its random roll (unused in the default AI profile) is replayed on reuse, so the random stream is unchanged. Choosing attackers on a 508-permanent varied board: about 10% less time; the quick suite played identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#fourteenth-round-is-my-life-in-danger-kept-with-its-roll-replayed-patch-0016). |
| `0017` reuse can-gain-keyword answers | "Could this creature gain first strike (or another keyword) from an ability?" is kept while the AI predicts a combat. Choosing attackers on a 508-permanent board where every creature has a keyword pump: 154 s → 34 s. The quick suite played identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#fifteenth-round-could-this-creature-gain-a-keyword-kept-patch-0017). |
| `0018` memo scope for every next-combat prediction | Combat answers are kept for every prediction of the next combats, not only while choosing attackers, so holding back blockers and checking whether a spell is safe reuse them too. The quick suite took 13.8% less time and played identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#sixteenth-round-one-memo-scope-for-every-next-combat-prediction-patch-0018). |
| `0019` memo scope for block assignment | Combat answers are kept whenever the AI assigns blockers: its real block declarations, not only predicted ones. Predicting blocks on a 508-permanent board where every creature has a keyword pump: 9.7 s → 0.49 s; on a varied board 45% less time. The quick suite played identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#seventeenth-round-one-memo-scope-for-every-block-assignment-patch-0019). |
| `0020` reuse pump-cost answers per ability | Whether the AI can pay for a creature's keyword pump is checked once per ability while it predicts a combat, instead of once per creature and combat. Choosing attackers on a 508-permanent pumps board: 13% less time. The quick suite played identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#eighteenth-round-pump-costs-checked-once-per-ability-patch-0020). |
| `0021` static-ability holders on an unchanged board | While the AI predicts a combat (the board can't change), rules checks for static abilities of a kind ("can't block", "can't be blocked by", hexproof ignored...) look only at cards that have one, instead of every card in play. The quick suite took 9.9% less time and played identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#nineteenth-round-static-abilities-looked-up-only-on-cards-that-have-them-patch-0021). |
| `0022` skip spell-only alternative costs for abilities | When the AI lists what a permanent's abilities could cost, it skips the search for alternative costs ("you may pay ... rather than pay this spell's mana cost") while every such effect in the game applies only to spells. The quick suite took about 2% less time and played identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#twentieth-round-spell-only-alternative-costs-skipped-for-abilities-patch-0022). |
| `0023` scan combat ability holders once per prediction | Four scans of the whole battlefield inside block prediction's per-pair loop (regeneration and damage-prevention abilities, power and toughness statics, named damage doublers) now run once while the AI predicts on an unchanged board, and each caller walks only the cards found, in the same order. Choosing attackers at 516 permanents on a board of Grizzly Bears: 10.8 s → 4.87 s; the quick suite took 6.2% less time and played identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#twenty-second-round-per-pair-battlefield-scans-done-once-per-prediction-patch-0023). |
| `0024` memoize pump costs, replaying AI memory | Whether a power or toughness pump can be paid for is kept per ability while the AI predicts a combat. A reused answer also repeats what the original check wrote to the AI's memory (the costs it noted as unpaid), so later decisions see the same memory. Choosing attackers at 516 permanents on a varied board: 17.4 s → 9.1 s; the quick suite played identically, with 0 mismatches in verify mode. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#twenty-third-round-pump-costs-memoized-with-their-side-effects-replayed-patch-0024). |
| `0025` index library cards whose abilities may be active | The three rules scans that run before every priority (static abilities, triggers, replacement effects) skip library cards that have no ability able to work from the library, through a per-card index kept up to date as cards change. Full suite: 6.2% less time (ordinary games 12%), 22 of 22 played identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#twenty-fourth-round-library-cards-left-out-of-the-rules-scans-patch-0025). |
| `0026` thread-safe shared state, per-game AI caches | Fixes state that games running at the same time shared: Doomsday plans keyed by player id, solver caches that other games could evict, unsynchronized static maps, and non-atomic game ids. The 200-game tournament suite plays identically with 1, 4 or 6 workers, beside another JVM, and with identity hash codes shifted. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#twenty-sixth-round-state-shared-between-games-patch-0026). |
| `0027` index attacking bands, skip absent cost and block statics | Block-cost checks look only at cards with a "can't block unless you pay" ability; the combat keeps an index from each attacker to its band and defender; cost changes and named damage doublers are found without hashing every permanent. Choosing attackers at 1016 permanents: lure 415 s → 4.9 s, pumps 199 s → 38.7 s, every other board 30–70% less. The tournament suite played 200 of 200 games identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#twenty-seventh-round-lure-and-pump-boards-patch-0027). |
| `0028` lure attackers once per prediction, memo scope for attack evaluation | While the AI predicts on an unchanged board, the lure check visits only attackers that have a lure keyword, listed once per combat. The AI's evaluation of each candidate attacker against every possible blocker now reuses combat answers, as next-combat and block predictions already did (0018, 0019). Choosing attackers at 1016 permanents: bears 16.8 s → 7.9 s, mixed 33.3 s → 25.9 s. The tournament suite played 200 of 200 games identically. Details in [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#twenty-eighth-round-the-homogeneous-boards-patch-0028). |
| `0029` map commander references leniently in game copies | A copy of the game (Forge's simulation, and the bench's resource engines) wired commanders, commander damage and effect cards with a map that throws for a card not in the copy, such as the commander of a player who has left the game. It now uses the copier's lenient map, and skips what isn't there, as the player code already expected. With resource engines on, this ended 16 of 200 tournament games in an error. Default play is unchanged (22 of 22 games identical). Details in [docs/AI_COMPETENCY.md](docs/AI_COMPETENCY.md#patch-0029-game-copies-that-outlive-a-commander). |
| `0030` combo-aware removal targets (on by default in the bench) | With `Game.AI_COMBO_TARGETING` (bench setting `aiComboTargeting`; `-Dbench.comboTargeting=false` turns it off), the AI's removal aims first at a piece of a combo its controller has assembled on the battlefield. It uses the catalogue and the 2,176 two-card Commander combos Forge ships, and a lone piece gets no bonus. Off, play is unchanged (22 of 22 games identical). Details in [docs/AI_COMPETENCY.md](docs/AI_COMPETENCY.md#change-2-combo-aware-removal-targets-patch-0030-setting-aicombotargeting). |
| `0031` deterministic combo plays without Monte Carlo (off by default) | `Game.AI_SURE_PLAYS` (`-Dbench.surePlays=true`) gives the normal AI the loops and sure wins of Forge's planning layer, which need no rollouts: Heliod + Walking Ballista goes round its loop. `Game.AI_COMBO_ASSEMBLY` adds combo assembly separately. The Affinity cast order, written for the rollouts, now comes with Monte Carlo only. Off, play is unchanged. Details in [docs/AI_COMPETENCY.md](docs/AI_COMPETENCY.md#audit-which-planning-components-need-monte-carlo). |
| `0032` deck-aware combo knowledge (on by default in the bench) | `Game.AI_DECK_COMBOS` hands every AI seat the same list of each deck's combos (`DeckCombos`). The bench builds it from the decklists, Forge's catalogue and a local Commander Spellbook snapshot (`-Dbench.deckKnowledge=false` turns it off). Combo-aware removal then weighs an opponent's pieces by the combos of that opponent's own deck. Off, play is unchanged. Details in [docs/AI_COMPETENCY.md](docs/AI_COMPETENCY.md#change-5-offline-combo-knowledge-and-deck-aware-seats-patch-0032-setting-aideckknowledge). |
| `0033` combo threat weights by kind; combo-completing counters (with `0030`'s setting) | Combo-aware removal weighs a combo by what it does. A win or lock combo gets +1000, unbounded mana +250, a resource loop +50, so a lethal creature stays the target over a loop with no outlet. Forge's counter AI always counters the last card of an opponent's winning combo. Off (combo targeting off), play is unchanged. Details in [docs/AI_COMPETENCY.md](docs/AI_COMPETENCY.md#change-6-threat-weights-by-kind-and-combo-completing-counters-patch-0033-with-aicombotargeting). |

All speed patches together (0005–0025 with the JIT flag) against Forge with only the functional patches: the 22-game speed suite takes 612 s of game time instead of 4,474 s (−86%; worst game 64 s instead of 846 s; 8.2× the games per hour at four games at once), and all 22 games play identically. See [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md#cumulative-original-forge-against-patches-through-0025). Patches 0026–0028 changed no game of the 200-game tournament suite; they fix state shared between games and speed up attack selection on large boards.

Nothing is deployed, and no paid resources are created by this repo.

Licensing: Forge is GPL-3.0 and this code links against it, so Commander Bench is GPL-3.0-or-later (see `LICENSE`). Distributing binaries means offering the corresponding source.

## Layout

```
engine/      Java 17 bench engine (Maven); the in-game window is engine/src/main/java/bench/ui; tests in engine/src/test
decks/       example decklists (Ghave saprolings, two official precons, a 3-card revision)
docs/        Forge evaluation and speed profile, tournament results (results/ holds the run's report and CSVs); img/ holds README screenshots
bench/       the speed benchmark's game suites
patches/     small Forge patches (applied by setup.sh); patches/forge/tools has the scripts that generate parts of 0005, 0006 and 0007
scripts/     setup.sh, import-deck.sh, forge.sh, run.sh, test.sh
vendor/      Forge checkout (created by setup.sh, not committed)
runs/        results (not committed)
```
