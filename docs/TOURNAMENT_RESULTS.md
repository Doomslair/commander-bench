# Tournament results: Ghave and 15 precons

Results of one real run of the tournament mode, with the code at this commit. Every number below comes from that run's own output, copied unchanged into [`docs/results/tournament-ghave-final/`](results/tournament-ghave-final/):

| File | What it holds |
|---|---|
| [`report.txt`](results/tournament-ghave-final/report.txt) | The full text report: standings, every playoff game, how it was run, limitations |
| [`standings.csv`](results/tournament-ghave-final/standings.csv) | One row per deck: points, average placement, wins, placement shares, seat counts, final rank |
| [`games.csv`](results/tournament-ghave-final/games.csv) | One row per seat per game (880 rows): seed, end, turns, points, placement, elimination turn, seconds |
| [`config.json`](results/tournament-ghave-final/config.json) | The exact settings and decklists, to run it again |

These are results between these decks **under Forge's AI**, with every seat played by the same AI. They are not predictions of how the decks do at a real table.

## The field and the settings

- **16 decks.** The Ghave saprolings list ([`decks/ghave-saprolings.txt`](../decks/ghave-saprolings.txt)) and 15 official Commander precons drawn at random (seed 1) from Forge's precons (`--precons 15`). The precon lists are Forge's community transcriptions, unmodified.
- **Qualification:** 200 pods. All 1,820 four-deck combinations would take about a day on 4 cores, so a balanced sample was played: every deck played exactly 50 pods, no combination was repeated, every pair of decks met 8–11 times (mean 10), and each deck sat in each seat 12 or 13 times.
- **Playoffs:** 4 games per semifinal and in the grand final, seats rotated so each deck went first once.
- **Limits:** 25 rounds (100 game turns), 1,000 permanents on the battlefield, 600 s of time per game.
- **AI:** Forge's Default profile, Monte Carlo search off (needed for reproducible games), and patch 0004 on, so the AI also plays the cards Forge marks as hard for it.
- **Seed:** base seed 1. Qualification pod *i* uses seed 1 + *i*.
- **Run:** 4 games at once, 74 minutes of wall-clock time (4.5 hours of summed game time).

## Champion: First Flight [SCD] [2022]

| Final rank | Deck | How it got there |
|---:|---|---|
| 1 | First Flight [SCD] [2022] | 2nd in qualification; won semifinal B by 1 point; won the grand final on points (8) |
| 2 | Draconic Destruction [SCD] [2022] | 6th in qualification; won semifinal C; 7 points in the final |
| 3 | Enhanced Evolution [C20] [2020] | Top qualifier (102 points); won semifinal A with 3 of 4 games; 6 points in the final |
| 4 | Scions & Spellcraft [FIC] [2025] | 4th in qualification; won semifinal D; 3 points in the final |

Each of the four finalists won exactly one of the four final games, so the title went to points from the other placements. First Flight came 3rd, 2nd, 1st and 2nd: 8 points against Draconic Destruction's 7.

## Qualification standings

Ranked by points, then average placement, then win rate. 50 games per deck, 150 points available per deck.

| Rank | Deck | Points | Avg place | Win % | 1st | 2nd | 3rd | 4th | Went out in |
|---:|---|---:|---:|---:|---:|---:|---:|---:|---|
| 1 | Enhanced Evolution [C20] [2020] | 102.0 | 1.96 | 40 | 40% | 30% | 24% | 6% | final (3rd) |
| 2 | First Flight [SCD] [2022] | 98.0 | 2.04 | 42 | 44% | 22% | 20% | 14% | **champion** |
| 3 | Draconic Rage [AFC] [2021] | 96.0 | 2.08 | 38 | 38% | 32% | 14% | 16% | semifinal |
| 4 | Scions & Spellcraft [FIC] [2025] | 90.0 | 2.20 | 42 | 42% | 16% | 22% | 20% | final (4th) |
| 5 | Blight Curse [ECC] [2026] | 80.0 | 2.40 | 30 | 30% | 22% | 26% | 22% | semifinal |
| 6 | Draconic Destruction [SCD] [2022] | 80.0 | 2.40 | 30 | 30% | 20% | 30% | 20% | final (2nd) |
| 7 | Quantum Quandrix [C21] [2021] | 80.0 | 2.40 | 20 | 22% | 38% | 18% | 22% | semifinal |
| 8 | Fae Dominion [WOC] [2023] | 76.0 | 2.48 | 22 | 22% | 24% | 38% | 16% | semifinal |
| 9 | Abzan Armor [TDC] [2025] | 74.0 | 2.52 | 20 | 20% | 32% | 24% | 24% | semifinal |
| 10 | Cabaretti Cacophony [NCC] [2022] | 72.5 | 2.55 | 20 | 20% | 36% | 13% | 31% | semifinal |
| 11 | Spirit Squadron [VOC] [2021] | 72.0 | 2.56 | 24 | 24% | 24% | 24% | 28% | semifinal |
| 12 | Counter Intelligence [EOC] [2025] | 62.5 | 2.75 | 12 | 14% | 21% | 41% | 24% | semifinal |
| 13 | Mishra's Burnished Banner [BRC] [2022] | 61.5 | 2.77 | 14 | 14% | 25% | 31% | 30% | semifinal |
| 14 | ghave-saprolings | 60.0 | 2.80 | 20 | 20% | 18% | 24% | 38% | semifinal |
| 15 | Grand Larceny [OTC] [2024] | 51.5 | 2.97 | 6 | 8% | 28% | 23% | 41% | semifinal |
| 16 | Landing Party [TRC] [2026] | 44.0 | 3.12 | 12 | 12% | 12% | 28% | 48% | semifinal |

Notes on the table:
- **Win % and 1st % differ** for a few decks. Win % counts only games the deck actually won. 1st % also counts games that ended without a winner (turn limit, board limit or timeout) where the deck was ranked 1st on life. A deck that shared a place has a fractional share (e.g. Cabaretti's 13% 3rd place).
- **Ties at 80 points** (Blight Curse, Draconic Destruction, Quantum Quandrix) were also tied on average placement (2.40). The tiebreak is win rate, then a seeded lottery: Quantum Quandrix ranks last of the three on win rate, and the lottery put Blight Curse ahead of Draconic Destruction.
- With exactly 16 decks, every deck reached the semifinals, so qualification decided only the seeding.

## Semifinals and final

The full game-by-game list, with seeds and placements, is in [`report.txt`](results/tournament-ghave-final/report.txt).

| Pod | Decks (seed) | Winner | Points | Game winners |
|---|---|---|---|---|
| A | 1, 8, 9, 16 | Enhanced Evolution (1) | 11 / 8 / 5 / 0 | Enhanced Evolution ×3, Abzan Armor |
| B | 2, 7, 10, 15 | First Flight (2) | 7 / 6 / 6 / 5 | Grand Larceny, Quantum Quandrix, First Flight; game 4 timed out |
| C | 3, 6, 11, 14 | Draconic Destruction (6) | 8 / 6 / 5 / 5 | Draconic Rage, Draconic Destruction, Ghave ×2 |
| D | 4, 5, 12, 13 | Scions & Spellcraft (4) | 8 / 7 / 5 / 4 | Scions & Spellcraft ×2, Counter Intelligence, Mishra's Burnished Banner |
| Final | 1, 2, 6, 4 | First Flight | 8 / 7 / 6 / 3 | Draconic Destruction, Scions & Spellcraft, First Flight, Enhanced Evolution |

Decks knocked out in the semifinals are ranked 5th–16th by their semifinal points, then wins, then average placement, then qualification seed. The full order is in the report's FINAL RANKING section.

**The champion's semifinal depended on a timed-out game.** After three games of pod B, Quantum Quandrix led with 6 points to First Flight's 5. Game 4 (seed 10001004) hit the 600 s limit on game turn 62 with no winner. It was scored by life: Cabaretti 1st, First Flight 2nd, Grand Larceny 3rd, Quantum Quandrix 4th. That put First Flight ahead, 7 to 6. Where a game hits the time limit depends on the machine's speed. On a faster machine that game could play on and end differently, and a different deck could reach the final. Every other playoff game ended with a winner.

## The Ghave deck

- **Qualification:** 14th of 16, with 60 points (2.80 average placement). It won 10 of 50 games (20%), as many as several mid-table precons, but came 4th in 38% of its games, more often than any deck except Landing Party (48%) and Grand Larceny (41%). It tends to either win or go out first.
- **Semifinal C:** it won 2 of the 4 games (turns 44 and 34), more than any other deck in the pod. It came 4th in the other two, so its 6 points fell short of Draconic Destruction's 8 (one win, three 2nd/3rd places). Final rank 7th.
- **The 3/2/1/0 scoring** rewards steady placements more than wins: a deck with two wins and two last places (6 points) loses to one with a win, two 2nds and a 3rd (10 points).

## Games that ended without a winner

215 of 220 games (97.7%) ended with a winner. None crashed, so no game was voided.

| Game | Seed | End | Game turn | Notes |
|---|---:|---|---:|---|
| Qualification pod 63 | 63 | timeout | 58 | |
| Qualification pod 75 | 75 | timeout | 47 | |
| Qualification pod 112 | 112 | timeout | 87 | Draconic Rage eliminated on turn 68 |
| Qualification pod 173 | 173 | board limit | 26 | Over 1,000 permanents (a runaway token loop) |
| Semifinal B, game 4 | 10001004 | timeout | 62 | Decided pod B (see above) |

All five were scored by life total, as the rules say. No game reached the 25-round turn limit.

## Other observations

- **Seat balance:** qualification game winners by seat were 52 / 45 / 47 / 52 (seats 1–4, 196 decided games). This shows no clear first-seat advantage over this many games.
- **Game length:** median 47 game turns (about 12 rounds); shortest 26, longest 88. Median 40 s per game.
- **Run log:** the run log shows three `InterruptedException` stack traces from Forge's AI. They come from stopping timed-out games (the AI's search thread is interrupted) and don't affect any recorded result.

## Limitations

- **Sample, not exhaustive.** 200 of 1,820 possible pods (11%). Every deck played the same number of games and met every other deck 8–11 times, but not every combination of three opponents.
- **One game per qualification pod.** Commander games have high variance. A 50-game sample can't separate decks a few points apart: Draconic Rage (96) and Scions & Spellcraft (90) are not meaningfully different, and the three decks tied at 80 are tied. Large gaps are more telling, e.g. Enhanced Evolution (102) against Landing Party (44).
- **Short playoffs.** 4 games per pod decide each semifinal and the final. Both pod B and the final were decided by 1 point, and pod B by a timed-out game.
- **Timeouts depend on the machine.** The turn and board limits are reproducible anywhere; the 600 s limit is not. The 4 timed-out games could end differently on another machine. Forge's AI also has a per-decision time limit; on a much slower machine a long decision could be cut short and change a game.
- **Forge's AI plays every seat.** It misplays some decks more than others (it has no plan for combos and is cautious with counterspells), so these results measure deck plus AI, not deck alone.

## Watching or re-running these games

Every game can be replayed exactly from its seed. Game logs aren't committed (2 MB), but replaying regenerates them.

- **In the app:** run the tournament again (below), then on the Tournament tab use **Open…** and pick its folder. Under **Games**, double-click any game to watch it replayed on the board view.
- **From the command line:**

```bash
scripts/run.sh tournament --config docs/results/tournament-ghave-final/config.json --out runs/tournament-ghave-rerun
```

With the same seed and settings, every game that doesn't hit the 600 s limit plays out identically, and on similar hardware the whole tournament should match this one.
