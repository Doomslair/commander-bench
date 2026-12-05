# Strategic AI: where it stands and where it should go

December 2026, step 7 of the directive. **This is an architectural direction, not an implementation.** Nothing here has been built or measured. It records:
- what Forge's AI (stock and patched) already knows about strategy;
- what it lacks;
- the shape a strategic layer should take so that each part can be built, switched and measured on its own.

## Constraints any design must meet

- **No general search, no rewrite.** Strategy should steer the heuristic AI the way the patches 0030–0051 do: small, named facts that ability AIs and the attack and land code consult. Monte Carlo stays an optional refinement on top.
- **Within the performance budget against M0.** Updates are event-driven or cached per turn. No game copies, nothing that scales with the size of the library on every decision.
- **Deterministic.** No clock and no unseeded randomness. Use ordered collections, never an iteration order that depends on identity hashes. Benchmark games must replay, and stay identical with the switches off (speed suite, 22 of 22).
- **Fair to people.** In a game Forge hosts, the AI uses public information only: cards played, revealed or on the battlefield, and the commanders. It never uses decklists. Decklist knowledge (`AI_DECK_COMBOS`) stays for the benchmark and for games among AIs only, as [INTERACTIVE_AI.md](INTERACTIVE_AI.md) decided.
- **Switchable one by one.** Each part is a switch on `Game`, registered in `forge.ai.AiEnhancements`, off until a measurement says otherwise.

## What exists today

| area | exists | gap |
|---|---|---|
| deck strategy | `DeckPlan` (7 archetypes, from the whole deck), `ComboPlan` (combos, key cards, waits), `CommanderPlan` (up to 2 of 10 commander strategies). `ComboPlan` is read by about 40 heuristic sites | the archetype numbers are read almost only by Monte Carlo (`StrategicEvaluator`, the hold option, playout length) and the mulligan. The plan is fixed for the game: no early, middle or late game, and no notion of who is the beatdown |
| mana demand | stock mana reservation (`AiCardMemory` held sources, main 2, combat tricks); `LandPlanner` (next two land drops, colours); `RampPlan`; `sparesMana` | no forecast of demand beyond two land drops. Holding mana for instants is valued only in Monte Carlo (`holdUpBonus`, `controlFactor`). `GameStateEvaluator` still says "TODO evaluate holding mana open for counterspells" |
| matchup | sideboarding against the opponent's previous main deck (`SideboardAdvisor`); combo pieces by decklist (`DeckCombos`, bench only) and on the board (`AntiCombo`, `ComboTargeting`) | no model of an opponent's deck from what they have played. `DeckPlan` is computed for the AI's own deck only |
| resource preservation | stock `useRemovalNow`; `ComboGuard` (saves cantrips near a win, refuses wasted pieces); several guards; `StrategicEvaluator.answerTerm` (rollouts only) | no "keep this answer for a better target" outside rollouts. Nothing against over-committing creatures into a board wipe. `AiPlayDecision` has no reason for holding for value |
| multiplayer threat | stock `choosePreferredDefenderPlayer` (board evaluation, life deficit, monarch; then a random pick among the top scores; "TODO commander damage"); `AI_OPEN_DEFENDER`; `MassRemoval` hardest-hit; `AI_DAMAGE_ANY_OPPONENT` | threat is recomputed from the board each time, and elsewhere it is life only: `getWeakestOpponent()` is the only opponent `StrategicEvaluator` looks at. No model of who threatens the AI |
| strategic memory | `AiCardMemory` (including `REVEALED_CARDS`); controller fields for Monte Carlo budgets and failed casts | **card memory is wiped at every end of turn** (`PlayerControllerAi.resetAtEndOfTurn`, with a TODO saying so). Nothing remembers what opponents cast, countered or attacked. "Held up mana last turn" exists only as an unused config field (`holdForbidden`) |

The building blocks are fixed per-game deck facts. What is missing is the **game-time picture**: what each opponent has shown, what they threaten, what the AI will need its mana for next turn, and what it should keep in hand.

## The proposed shape: one strategic context per AI player

```
   game events (cast, resolve, counter, attack, wipe, reveal)
        │  subscriber, O(1) per event, public information only
        ▼
 StrategicContext (one per AI player, owned by AiController)
   ├─ Memory          per opponent: cards seen, interaction seen, attacks received, wipes cast
   ├─ OpponentModel   per opponent: archetype estimate, colours, likely answers (from Memory + board)
   ├─ ThreatModel     per opponent: board, combo proximity, commander damage, aim at the AI
   ├─ ManaDemand      the AI's next 2–3 turns: castables, colours, instant-speed reserve
   ├─ Role            beatdown / control against each opponent (DeckPlan + OpponentModel + race)
   └─ Holdings        answers worth keeping, and against what
        │  read-only queries, cached per turn (keyed on the game turn)
        ▼
 heuristic consumers: defender and removal choice, wipe valuation, land choice,
 counterspell decisions, attack commitment, mulligan; and StrategicEvaluator in rollouts
```

**Ownership and lifetime.**
- The context lives on `AiController` next to `flatMcDeckPlan`, for the whole game, and is not cleared at the end of a turn.
- `AiCardMemory` stays a per-turn scratch pad.

**Rollout copies.**
- A copy's AI starts from the real AI's context. The context is an immutable snapshot per turn, so copying it costs a reference.
- The copy does not record events. A rollout lasts one or two turns, and learning inside it would make rollouts disagree with each other.

**Information.**
- The memory records only what a person at the table could know.
- Hidden cards dealt by `HiddenInfoShuffler` in a rollout are never recorded.
- Decklist knowledge, where allowed, enters as a separate input to `OpponentModel`, behind `AI_DECK_COMBOS`, and never as memory.

## Each part, and the decisions it should change

1. **Memory** (foundation, little value alone)
   - Per opponent: cards cast and revealed (names, by turn); counterspells and instant-speed removal seen; whom they attacked and how hard; board wipes cast; cards discarded or exiled from hand.
   - Bounded: at most a few hundred entries per game.
   - First consumer: the counterspell and wipe questions below.

2. **Opponent model**
   - An archetype estimate per opponent from public cards, with the commander's colour identity and `CommanderPlan` applied to *their* commander. It reuses `DeckPlan.classify` on the seen cards, weighted by how many have been seen.
   - Also "has shown counters", "has shown wipes" and "plays at instant speed".

3. **Threat model**
   - Replaces the life-only weakest opponent and the per-call board score with one score per opponent and turn, from:
     - board evaluation;
     - combo proximity (`AntiCombo`, and `ComboTargeting` where decklists are allowed);
     - commander damage dealt to the AI (the stock TODO);
     - cards in hand and mana;
     - how much of their aggression has gone at the AI (memory).
   - Consumers: the defender pick (deterministic tie-break instead of the random pick, or the seeded random kept for variety), removal targets, the `MassRemoval` hardest-hit valuation, and `StrategicEvaluator` (score the table, not the weakest opponent).

4. **Mana demand**
   - Extends `LandPlanner`'s two-drop schedule into a demand per turn: which spells in hand become castable, which colours are short, how much mana to keep up for held instants.
   - Consumers:
     - land and ramp choice;
     - mana-sink activations (generalising `sparesMana`);
     - holding mana up outside Monte Carlo, using the existing `holdUpBonus` arithmetic as a heuristic;
     - "held up last turn and nothing came", which finally gives `holdForbidden` a writer.

5. **Role**
   - "Who is the beatdown": against each opponent, compare clocks (turns to kill each other from the board and `DeckPlan`) and the opponent model.
   - The beatdown commits and races. The control role holds answers and blocks.
   - Consumers: attack aggression (today a profile constant plus `lastAttackAggression`), trades, and the hold decision.

6. **Holdings** (resource preservation)
   - A heuristic counterpart of `StrategicEvaluator.answerTerm`: an answer in hand is reserved for the biggest expected threat (threat model, opponent model) when the current target is small.
   - Against over-commitment: when an opponent has shown or likely holds a wipe (opponent model) and the AI's board already wins the race, extra creatures stay in hand.
   - Both are new `AiPlayDecision` wait reasons, so `VetoLog` shows them.

## Measuring it

- **Fixtures first.** The fixture harness ([AI_COMPETENCY.md](AI_COMPETENCY.md)) gets one prepared state per question, for example: hold the removal for the commander; don't dump creatures into a known wipe deck; attack the opponent who is assembling a combo, not the one at the lowest life. The switch must turn the fixture's answer around and leave the speed suite identical.
- **Then games.** Pods and tournaments with the switch on and off. For anything that touches Monte Carlo, use the counted budget (`--mc-rollouts`, [SELECTIVE_MONTE_CARLO.md](SELECTIVE_MONTE_CARLO.md)) so the pairs replay. Results are reported with their sample sizes, and a handful of games is called exploratory.
- **Cost.** The speed suite and the decision-latency percentiles against the M0 ledger. A part that costs more than its fixtures justify stays off.

## Suggested order

1. **Memory and threat model together.** They replace a known weakness (life-only opponent choice, the random defender pick, the missing commander damage) in multiplayer Commander, which is what the benchmark plays most, and the memory is needed by everything after it.
2. **Opponent model**, from that memory.
3. **Mana demand.** It reaches every deck, and gives holding mana up to players without Monte Carlo.
4. **Holdings**, then **role**: the most judgement-heavy, best built once the models they read exist and have fixtures.

## Open questions

- **Rollout consistency.** Should Monte Carlo rollouts read the threat model, or keep their own end-of-turn evaluation? Reading it makes them agree with the heuristics; keeping their own keeps them an independent check. Measure both.
- **Random defender pick.** Is the stock randomness a feature (an AI that is hard to read) or noise? With the seeded stream it is reproducible either way. A person playing may prefer it.
- **What counts as fair memory.** For example, a card revealed by a tutor and then shuffled away. The rule above (what a person at the table could know) has to be written down card by card for reveals.
