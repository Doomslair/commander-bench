# Forge experiments (not applied by default)

`scripts/setup.sh` applies only `patches/forge/*.patch`. The patches here hold experiments that keep play legal but change AI decisions or the random stream. They are kept so their measurements can be reproduced, and are not part of the default build.

`0001-behavior-changing-ai-experiments.patch` applies on top of `patches/forge` through 0025. It adds three switches, all off by default: `forge.ai.exp.etbCounterPrefilter`, `forge.ai.exp.speculativeRandom` and `forge.ai.exp.predictionCache` (with `forge.ai.exp.predictionCache.verify`). With every switch off, the build plays exactly like the default one. Results are in `research/FORGE_EVALUATION.md`, under "Behavior-changing experiments, measured by tournament".

To try it:

```bash
scripts/setup.sh
git -C vendor/forge apply ../../patches/forge-experiments/0001-behavior-changing-ai-experiments.patch
```

Then rebuild Forge (or compile the four changed files into a directory and pass it in `BENCH_EXTRA_CP`), and set the switches in `JAVA_OPTS`, e.g. `JAVA_OPTS="-Xmx6g -XX:+UseParallelGC -Dforge.ai.exp.speculativeRandom=true"`. The next `scripts/setup.sh` removes the patch again.
