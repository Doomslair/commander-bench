# Tournament results: Ghave and 15 precons

Results of one real run of the tournament mode, with the code at this commit (Forge patches 0001–0005). Every number below comes from that run's own output, copied unchanged into [`docs/results/tournament-ghave-v2/`](results/tournament-ghave-v2/):

| File | What it holds |
|---|---|
| [`report.txt`](results/tournament-ghave-v2/report.txt) | The full text report: standings, every playoff game, how it was run, limitations |
| [`standings.csv`](results/tournament-ghave-v2/standings.csv) | One row per deck: points, average placement, wins, placement shares, seat counts, final rank |
| [`games.csv`](results/tournament-ghave-v2/games.csv) | One row per seat per game (880 rows): seed, end, turns, points, placement, elimination turn, seconds |
| [`config.json`](results/tournament-ghave-v2/config.json) | The exact settings and decklists, to run it again |

These are results between these decks **under Forge's AI**, with every seat played by the same AI. They are not predictions of how the decks do at a real table.

An earlier run of the same tournament, before patch 0005 and the action limit, is kept in [`docs/results/tournament-ghave-final/`](results/tournament-ghave-final/) for comparison; see [Compared with the earlier run](#compared-with-the-earlier-run).

## The field and the settings

- **16 decks.** The Ghave saprolings list ([`decks/ghave-saprolings.txt`](../decks/ghave-saprolings.txt)) and 15 official Commander precons drawn at random (seed 1) from Forge's precons (`--precons 15`). The precon lists are Forge's community transcriptions, unmodified.
- **Qualification:** 200 pods. All 1,820 four-deck combinations would take most of a day on 4 cores, so a balanced sample was played: every deck played exactly 50 pods, no combination was repeated, every pair of decks met 8–11 times (mean 10), and each deck sat in each seat 12 or 13 times.
- **Playoffs:** 4 games per semifinal and in the grand final, seats rotated so each deck went first once.
- **Limits:** 25 rounds (100 game turns), 1,000 permanents on the battlefield, 500 actions in one turn. These count, so they stop a game at the same point on any machine. A 30-minute safety net per game catches anything else.
- **AI:** Forge's Default profile, Monte Carlo search off (needed for reproducible games), and patch 0004 on, so the AI also plays the cards Forge marks as hard for it.
- **Seed:** base seed 1. Qualification pod *i* uses seed 1 + *i*.
- **Run:** 4 games at once, 52 minutes of wall-clock time (3.1 hours of summed game time).

## Champion: First Flight [SCD] [2022]

| Final rank | Deck | How it got there |
|---:|---|---|
| 1 | First Flight [SCD] [2022] | 2nd in qualification; won semifinal B on a tiebreak; won 3 of 4 games in the final (11 points) |
| 2 | Scions & Spellcraft [FIC] [2025] | 4th in qualification; won semifinal D with 3 of 4 games; 5 points in the final |
| 3 | Enhanced Evolution [C20] [2020] | Top qualifier (102 points); won semifinal A with 3 of 4 games; 4 points in the final |
| 4 | ghave-saprolings | 14th in qualification; won semifinal C with 3 of 4 games; 4 points in the final |

First Flight won the final outright: games 1–3 (on game turns 57, 61 and 65) and 2nd in game 4. Enhanced Evolution and Ghave tied on 4 points with no wins and the same average placement, so the higher qualification seed put Enhanced Evolution 3rd.

## Qualification standings

Ranked by points, then average placement, then win rate. 50 games per deck, 150 points available per deck.

| Rank | Deck | Points | Avg place | Win % | 1st | 2nd | 3rd | 4th | Went out in |
|---:|---|---:|---:|---:|---:|---:|---:|---:|---|
| 1 | Enhanced Evolution [C20] [2020] | 102.0 | 1.96 | 40 | 40% | 30% | 24% | 6% | final (3rd) |
| 2 | First Flight [SCD] [2022] | 98.0 | 2.04 | 42 | 44% | 22% | 20% | 14% | **champion** |
| 3 | Draconic Rage [AFC] [2021] | 96.0 | 2.08 | 38 | 38% | 32% | 14% | 16% | semifinal |
| 4 | Scions & Spellcraft [FIC] [2025] | 90.0 | 2.20 | 42 | 42% | 16% | 22% | 20% | final (2nd) |
| 5 | Quantum Quandrix [C21] [2021] | 81.0 | 2.38 | 22 | 24% | 36% | 18% | 22% | semifinal |
| 6 | Blight Curse [ECC] [2026] | 80.0 | 2.40 | 30 | 30% | 22% | 26% | 22% | semifinal |
| 7 | Draconic Destruction [SCD] [2022] | 80.0 | 2.40 | 30 | 30% | 20% | 30% | 20% | semifinal |
| 8 | Fae Dominion [WOC] [2023] | 76.0 | 2.48 | 22 | 22% | 24% | 38% | 16% | semifinal |
| 9 | Abzan Armor [TDC] [2025] | 74.0 | 2.52 | 20 | 20% | 32% | 24% | 24% | semifinal |
| 10 | Cabaretti Cacophony [NCC] [2022] | 72.5 | 2.55 | 20 | 20% | 36% | 13% | 31% | semifinal |
| 11 | Spirit Squadron [VOC] [2021] | 72.0 | 2.56 | 24 | 24% | 24% | 24% | 28% | semifinal |
| 12 | Counter Intelligence [EOC] [2025] | 62.5 | 2.75 | 14 | 14% | 21% | 41% | 24% | semifinal |
| 13 | Mishra's Burnished Banner [BRC] [2022] | 61.5 | 2.77 | 14 | 14% | 25% | 31% | 30% | semifinal |
| 14 | ghave-saprolings | 60.0 | 2.80 | 20 | 20% | 18% | 24% | 38% | final (4th) |
| 15 | Grand Larceny [OTC] [2024] | 50.5 | 2.99 | 6 | 6% | 30% | 23% | 41% | semifinal |
| 16 | Landing Party [TRC] [2026] | 44.0 | 3.12 | 12 | 12% | 12% | 28% | 48% | semifinal |

Notes on the table:
- **Win % and 1st % differ** for First Flight (42% against 44%) and Quantum Quandrix (22% against 24%). Win % counts only games the deck actually won. 1st % also counts games that ended without a winner (a limit or the safety net) where the deck was ranked 1st on life. A deck that shared a place has a fractional share (e.g. Cabaretti's 13% 3rd place).
- **Ties at 80 points** (Blight Curse, Draconic Destruction) were also tied on average placement and win rate; a seeded lottery put Blight Curse ahead.
- With exactly 16 decks, every deck reached the semifinals, so qualification decided only the seeding.

## Semifinals and final

The full game-by-game list, with seeds and placements, is in [`report.txt`](results/tournament-ghave-v2/report.txt).

| Pod | Decks (seed) | Winner | Points | Game winners |
|---|---|---|---|---|
| A | 1, 8, 9, 16 | Enhanced Evolution (1) | 11 / 5 / 8 / 0 | Enhanced Evolution ×3, Abzan Armor |
| B | 2, 7, 10, 15 | First Flight (2) | 8 / 8 / 5 / 3 | First Flight ×2, Draconic Destruction ×2 |
| C | 3, 6, 11, 14 | ghave-saprolings (14) | 4 / 7 / 3 / 10 | Blight Curse, ghave-saprolings ×3 |
| D | 4, 5, 12, 13 | Scions & Spellcraft (4) | 11 / 9 / 2 / 2 | Scions & Spellcraft ×3, Quantum Quandrix |
| Final | 1, 2, 14, 4 | First Flight | 4 / 11 / 4 / 5 | First Flight ×3, Scions & Spellcraft |

Points are listed in the order of the seeds. Decks knocked out in the semifinals are ranked 5th–16th by their semifinal points, then wins, then average placement, then qualification seed. The full order is in the report's FINAL RANKING section.

**Semifinal B went to the tiebreak.** First Flight and Draconic Destruction each won two games and finished level on points (8), wins (2) and average placement (2.00). First Flight went through as the higher qualification seed (2 against 7). Every playoff game ended with a winner.

## The Ghave deck

- **Qualification:** 14th of 16, with 60 points (2.80 average placement). It won 10 of 50 games (20%), as many as several mid-table precons, but came 4th in 38% of its games, more often than any deck except Landing Party (48%) and Grand Larceny (41%). It tends to either win or go out first.
- **Semifinal C:** it won 3 of the 4 games (game turns 32, 58 and 50) and took the pod with 10 points, ahead of Blight Curse's 7.
- **Final:** no wins; 2nd, 3rd, 4th and 3rd for 4 points. Final rank 4th.
- **In the earlier run** Ghave won 2 of 4 semifinal games but lost its pod on points (7th overall). Its semifinal pod was different there: the seeding changed when two qualification games that had timed out finished (see below). Four-game playoffs are a small sample: its final rank moved from 7th to 4th.

## Games that ended without a winner

218 of 220 games (99.1%) ended with a winner. None crashed, so no game was voided.

| Game | Seed | End | Game turn | Notes |
|---|---:|---|---:|---|
| Qualification pod 112 | 112 | timeout | 92 | Hit the 30-minute safety net 8 turns before the turn limit. Draconic Rage eliminated on turn 68 |
| Qualification pod 173 | 173 | action limit | 26 | More than 500 actions in one turn (a runaway token loop) |

Both were scored by life total, as the rules say. Pod 112 is the only result here that depends on the machine: on a faster machine it could reach the turn limit or a winner. It was a qualification game, so it moved points for the four decks in it but no playoff game.

## Compared with the earlier run

The earlier run used the same seed, decks and settings, without patch 0005 and the action limit, and with a 600 s time limit. Same seeds don't guarantee the same games across that change, because patch 0005 changes how Forge numbers some internal timestamps. Even so:

- **196 of 200 qualification games ended the same way:** same winner, on the same game turn. The four that changed were the four that hadn't finished. Pods 63 and 75 had timed out at 600 s and now finished with winners, on turns 65 and 60. Pod 112 timed out again, at turn 92 instead of 87. Pod 173 now stops at the action limit rather than the board limit, on the same turn.
- **The standings barely moved:** pod 63's winner, Quantum Quandrix, rose from 7th to 5th. That changed the semifinal pods, and with them the playoffs. First Flight was champion both times.
- **Speed:**

| | Earlier run | This run |
|---|---:|---:|
| Wall-clock time (4 games at once) | 74 min | 52 min |
| Summed game time | 16,251 s | 11,148 s |
| Qualification games that ended the same way (196) | 12,286 s | 7,638 s (38% less) |
| Median game | 40.2 s | 27.5 s |
| 90th / 95th / 99th percentile game | 149 / 219 / 600 s | 87 / 120 / 367 s |
| Slowest game | 605 s (timeout) | 1,805 s (pod 112, safety net) |

For the last 7 minutes of qualification (13% of the run) only pod 112 was playing: the playoffs need the final standings, so three of the four cores sat idle.

## Other observations

- **Seat balance:** qualification game winners by seat were 53 / 46 / 47 / 52 (seats 1–4, 198 decided games). This shows no clear first-seat advantage over this many games.
- **Game length:** median 47.5 game turns (about 12 rounds); shortest 26, longest 92. Median 27.5 s per game.
- **Run log:** no exceptions. The earlier run's `InterruptedException` traces came from stopping timed-out games at 600 s.

## Limitations

- **Sample, not exhaustive.** 200 of 1,820 possible pods (11%). Every deck played the same number of games and met every other deck 8–11 times, but not every combination of three opponents.
- **One game per qualification pod.** Commander games have high variance. A 50-game sample can't separate decks a few points apart: Draconic Rage (96) and Scions & Spellcraft (90) are not meaningfully different, and the decks tied at 80 are tied. Large gaps are more telling, e.g. Enhanced Evolution (102) against Landing Party (44).
- **Short playoffs.** 4 games per pod decide each semifinal and the final. Semifinal B was decided by a tiebreak.
- **One game depends on the machine.** The turn, board and action limits are reproducible anywhere; the 30-minute safety net is not, and it stopped pod 112. Forge's AI also has a per-decision time limit; on a much slower machine a long decision could be cut short and change a game.
- **Forge's AI plays every seat.** It misplays some decks more than others (it has no plan for combos and is cautious with counterspells), so these results measure deck plus AI, not deck alone.

## Watching or re-running these games

Every game can be replayed exactly from its seed. Game logs aren't committed (2 MB), but replaying regenerates them.

- **In the app:** run the tournament again (below), then on the Tournament tab use **Open…** and pick its folder. Under **Games**, double-click any game to watch it replayed on the board view.
- **From the command line:**

```bash
scripts/run.sh tournament --config docs/results/tournament-ghave-v2/config.json --out runs/tournament-ghave-rerun
```

With the same seed and settings, every game that doesn't hit the 30-minute safety net plays out identically, and on similar hardware the whole tournament should match this one.
