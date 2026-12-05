# Research notes

How Commander Bench was built and measured. None of this is needed to use it; see the [README](../README.md) and the [guide](../docs/GUIDE.md) for that.

| File | What's in it |
|---|---|
| [FORGE_PATCHES.md](FORGE_PATCHES.md) | Every patch applied to Forge and what it changed, and how the speed benchmark works |
| [FORGE_EVALUATION.md](FORGE_EVALUATION.md) | Why Forge, what is reused from it, and the speed investigation: profiles, each round of optimization, board-size scaling, determinism |
| [AI_COMPETENCY.md](AI_COMPETENCY.md) | Improving Forge's AI without slowing tournaments down: resource engines, combo-aware removal, deck knowledge, fixtures, and the time and memory budget |
| [TOURNAMENT_RESULTS.md](TOURNAMENT_RESULTS.md) | The results of one real tournament: the Ghave deck against 15 precons |
| [results/](results/) | The raw data behind these pages: tournament reports and CSVs, board-size scaling runs |
