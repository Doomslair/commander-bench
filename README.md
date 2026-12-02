# Commander Bench

Playtest and benchmark Magic: The Gathering Commander decks with the open-source [Forge](https://github.com/Card-Forge/forge) game (GPL-3.0, ~34,000 cards).

- **Playtest:** paste a plain-text decklist, then play it in Forge's desktop game. No server or browser is involved.
- **Benchmark (optional):** seeded goldfish and precon-pod runs that show when a deck's engines come online and compare revisions. These are not real-table win rates.

Everything runs on your machine in Java. Nothing runs in Google AI Studio and no LLM is involved. Forge's crash reporter (Sentry) stays switched off, so nothing is sent anywhere.

## Setup (once)

Requirements: git, JDK 17+ (21 recommended), Maven 3.8+, about 3 GB of disk, 8 GB RAM. On Windows, run the scripts from Git Bash.

```bash
scripts/setup.sh
```

This clones Forge at a pinned commit into `vendor/forge`, applies the patch in `patches/forge/`, and builds Forge and this project. The first run takes about 5–10 minutes; later runs take seconds.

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

## Benchmark (optional)

```bash
scripts/run.sh goldfish --deck decks/ghave-saprolings.txt --trials 10 --threads 4
```

This prints a summary and writes results to `runs/`. See [Command line](#command-line) for all commands. `scripts/run.sh server` starts an optional local dashboard at http://127.0.0.1:8787 for viewing and comparing runs; nothing else needs it.

To check the setup:

```bash
scripts/run.sh proof
```

```bash
scripts/test.sh
```

- **`proof`** (about 30 s) boots Forge headless, imports a decklist and reports an unsupported card, plays a seeded game against 3 passive opponents, and replays it to show the result is identical.
- **`test.sh`** runs 14 JUnit tests, including real Forge games and all three import paths.

See [docs/FORGE_EVALUATION.md](docs/FORGE_EVALUATION.md) for what was evaluated and what is reused from Forge.

## Using the dashboard (optional)

1. **New run.** Paste a plain-text decklist, or load an official precon, then press **Check deck**. Every line that does not resolve to a Forge card is listed with its line number. A run with unsupported cards is refused unless you explicitly choose "Run without them", and the result then carries a banner saying so.
2. **Capacity goldfish settings.**
   - Defaults: 100 trials, 3 passive opponents (2 also available), checkpoints at the end of your turns 1, 3, 5, 10 and 20.
   - Five objective runs: damage, mana, cards, interaction and board.
   - Presets:

     | Preset | Trials | Plan variants |
     |---|---|---|
     | Quick | 10 | 1 |
     | Standard | 100 | 2 (switch turns 1, 5) |
     | Thorough | 100 | 3 |

   - The form shows a rough runtime estimate before you start.
3. **Revisions.** Choose "Revision of" when starting run B. B then reuses A's seeds and settings, and cards both lists share are placed in the same library positions, so only the swapped cards move.
4. **Run view.**
   - Per objective: a chart of the median with 25–75 and 10–90 percentile bands.
   - A metric × checkpoint table, by checkpoint or as gains between checkpoints.
   - "% of trials ≥ threshold" for any metric.
   - Flags: demonstrated loops, activation cap hits, games that ended early.
   - A trial list with the **play log** of the variant that produced each best value. `[steer]` lines are objective-steered plays; everything else is Forge's AI.
   - CSV and JSON export.
5. **Compare.**
   - Per seed, B − A at each checkpoint: median, mean and p10/p90 of the difference, plus % of seeds where B was better, the same, or worse.
   - Charts with A and B overlaid.
   - CSV export.
6. **Precon pods.**
   - Each trial seats your deck with 2 (or 3) distinct official precons, piloted by Forge's AI.
   - The pod, seating and shuffles are seed-controlled.
   - Configurable pilot policy (pingers ping instead of attacking, always attack, AI profile).
   - Reports win rate with a Wilson 95% interval, results by seat and by opponent, and logs.
   - Labelled as performance against those decks and pilots, not a real-table win rate.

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
| Precon pods | `scripts/run.sh pods --deck decks/arcane-maelstrom-precon.txt --trials 100 --opponents 2` |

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

**Labelled assumptions.** Every run page and export lists them in full. The main ones:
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

A Standard run (100 trials, 2 variants, to turn 20) is about 1,000 games, roughly **1–3 hours on 4 cores**. Use Quick (10 trials) while iterating, and Standard or Thorough for the comparison you keep. Results are identical whatever the thread count.

## Hosted option (not enabled)

Nothing is deployed, and no paid resources are created by this repo. The server has **no authentication** and binds to 127.0.0.1 by default. A realistic hosted setup:

1. **A VM with Docker** (4–8 vCPU, 8–16 GB RAM, ~10 GB disk; e.g. a small Compute Engine / EC2 / Hetzner instance).

   ```bash
   docker build -t commander-bench .
   ```

   ```bash
   docker run -d -p 127.0.0.1:8787:8787 -v /srv/bench-runs:/app/runs commander-bench
   ```

   Then reach it through an SSH tunnel:

   ```bash
   ssh -L 8787:127.0.0.1:8787 your-vm
   ```

   Or put it behind an authenticating reverse proxy (e.g. Cloud IAP, oauth2-proxy). Long runs suit a VM because jobs run in the background for hours.

2. **Serverless containers** (e.g. Cloud Run) work for the dashboard and short runs only if CPU stays allocated between requests and access is restricted with IAM. Long runs are better as batch jobs (`scripts/run.sh goldfish ...` in Cloud Run Jobs / AWS Batch) writing to a bucket.

Licensing: Forge is GPL-3.0 and this code links against it, so Commander Bench is GPL-3.0-or-later (see `LICENSE`). Distributing the container or binaries means offering the corresponding source.

## Layout

```
engine/      Java 17 bench engine (Maven), tests in engine/src/test
dashboard/   static dashboard (index.html, app.js, style.css), served by the engine
decks/       example decklists (Ghave saprolings, two official precons, a 3-card revision)
docs/        Forge evaluation
patches/     small fix to Forge's in-game deck importer (applied by setup.sh)
scripts/     setup.sh, import-deck.sh, forge.sh, run.sh, test.sh
vendor/      Forge checkout (created by setup.sh, not committed)
runs/        results (not committed)
```
