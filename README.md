# Commander Bench

Playtest and benchmark Magic: The Gathering Commander decks with [Forge](https://github.com/Card-Forge/forge), the open-source rules engine (about 34,000 cards).

Paste a decklist and you can:

- **Play it** yourself in Forge's desktop game, or in **Forge Adventure** (included, with the same improved AI).
- **Test it** against official Commander precons, with every opponent played by Forge's AI. You get a win rate, how each game went, and which of your cards the AI actually managed to use.
- **Goldfish it**: see how fast it develops (damage, mana, cards, board) against opponents who do nothing.
- **Run a tournament** between many decks and watch any game, live or as a replay.

Everything runs on your own machine. Results are reproducible: the same seed always plays the same game. They are results against Forge's AI, not real-table win rates.

![Replay of a tournament game](docs/img/watch-replay.png)

## Download (Windows)

**[Download CommanderBench-Setup.exe](https://github.com/Doomslair/commander-bench/releases/latest/download/CommanderBench-Setup.exe)** and run it. That's all: it installs Commander Bench, adds Start menu and desktop shortcuts and starts it. No administrator rights; Java and everything else is included. Windows 10 or 11, 64-bit.

- Windows may show "Windows protected your PC", because the installer is not code-signed. Click **More info**, then **Run anyway**.
- The first start unpacks the card data, which takes about a minute.
- **Updates are automatic.** When it starts, Commander Bench checks for a newer build and asks before updating. It downloads only the parts that changed (often a few MB, not the whole installer) and keeps your decks, settings and results. Without an internet connection it simply starts. If you installed it before the update check existed (the first installer, early December 2026), run the installer once more to get it.
- **Forge Adventure** is included: start it from the **Forge Adventure** shortcut. It shares the card data, decks and settings with Commander Bench. An installation that gets it through an update gets a Start menu shortcut at its next start.
- To remove it: Settings, Apps, Commander Bench, Uninstall.

The link always gives the newest build of `main`. Every change is built, installed and started on a Windows machine as a check before it is published on the [releases page](https://github.com/Doomslair/commander-bench/releases/latest). More in [docs/WINDOWS-PORTABLE.md](docs/WINDOWS-PORTABLE.md).

To build it yourself, or on Linux or macOS, use the setup below.

## Setup

You need git, JDK 17 or newer (21 recommended), Maven 3.8+, about 3 GB of disk and 8 GB of RAM. On Windows, run the scripts from Git Bash.

```bash
scripts/setup.sh
```

This downloads Forge at a fixed version into `vendor/forge`, applies this project's patches and builds everything. The first run takes 5–10 minutes.

## Quick start

**Import a deck.** A decklist is plain text, one card per line. The card under `// Commander` is the commander; other `// Headings` are just groups.

```
// Commander
1 Ghave, Guru of Spores

// Creatures
1 Slimefoot, the Stowaway
...
```

```bash
scripts/import-deck.sh decks/ghave-saprolings.txt
```

It tells you about any card Forge doesn't know, and refuses the deck until you fix it (or pass `--allow-missing`).

**Play it, or test it.**

```bash
scripts/forge.sh
```

This opens Forge. To play, go to **Constructed**, set **Format: Commander**, and pick your deck. To test, click **Commander Bench** on the home screen. Its window has three tabs:

| Tab | What it does |
|---|---|
| **Test vs precons** | Your deck plays seeded games against random precons. You get the win rate, each game's log, and results by opponent, turn and seat |
| **Goldfish** | Your deck against passive opponents, measured at turns 1, 3, 5, 10 and 20 |
| **Tournament** | Four-player pods between 16 or more decks, playoffs and a final, with live and replay viewing |

**Or use the command line.**

```bash
scripts/run.sh pods --deck decks/ghave-saprolings.txt --trials 20 --opponents 3
```

```bash
scripts/run.sh tournament --precons 15 --lists decks/ghave-saprolings.txt --threads 4
```

Results are saved under `runs/`. A four-player game takes 10–90 seconds of computer time.

## Learn more

- **[docs/GUIDE.md](docs/GUIDE.md)**: every mode and setting, tournament rules, what each number measures, the full command line, and the AI settings.
- **[research/](research/)**: how this was built and measured. Forge's evaluation and speed work, the patches to Forge, AI play improvements, and the results of real tournament runs.

## Checking that it works

```bash
scripts/test.sh
```

This runs the tests (about a minute), including real Forge games and checks that games replay exactly.

## Project layout

```
engine/      the Java code (Maven); the in-game window is in engine/src/main/java/bench/ui
decks/       example decklists
bench/       benchmark game suites and the tournament configs they replay
patches/     changes to Forge, applied by setup.sh
scripts/     setup, import, launch, run and test scripts
docs/        the user guide
research/    write-ups and data from the development work
vendor/      Forge, downloaded by setup.sh (not committed)
runs/        your results (not committed)
```

## License

Forge is GPL-3.0 and this project links against it, so Commander Bench is GPL-3.0-or-later (see `LICENSE`). Nothing is sent anywhere: Forge's crash reporter stays off, and no network access is needed after setup.
