package bench;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import forge.util.MyRandom;
import forge.ai.ComputerUtilCost;
import forge.ai.simulation.GameSimulator;
import forge.card.MagicColor;
import forge.card.mana.ManaCost;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.cost.Cost;
import forge.game.cost.CostPart;
import forge.game.cost.CostPartMana;
import forge.game.cost.CostRemoveCounter;
import forge.game.cost.CostSacrifice;
import forge.game.mana.Mana;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Resource engines on a player's own board: activated abilities that turn mana, +1/+1 counters and creatures into one
 * another, and the triggers that make opponents lose life along the way (Ghave, Guru of Spores with Ashnod's Altar and
 * Doubling Season; a drain such as Mirkwood Bats or Blood Artist).
 * <p>
 * Forge's AI judges each activation on its own. It turns Ghave's counters into Saprolings, but it never sacrifices a
 * token to Ashnod's Altar for mana outside of paying for a spell, and it never sees that abilities together make more
 * than they cost. This class looks for such combinations and plays them, one real activation at a time:
 * <ol>
 *   <li><b>Gate.</b> Only a board where the player has an ability that sacrifices a creature and an ability that makes
 *       creatures or counters is looked at further. Everywhere else this costs a scan of the player's permanents.</li>
 *   <li><b>Measure.</b> What each candidate ability does is measured, not derived: it is played in a copy of the game
 *       ({@link GameSimulator}) and the change in floating mana, creatures, +1/+1 counters and life is read. Doublers,
 *       drain triggers and replacement effects are counted by Forge's own rules. What each ability needs to be played
 *       (generic mana, counters removed, creatures sacrificed) is read from its cost. The measurement is redone only
 *       when the permanents on the battlefield change.</li>
 *   <li><b>Cycles.</b> A combination of activations (up to {@link #MAX_REPEAT} of each) whose net change uses no
 *       resource up and gains something is a cycle. A cycle that makes every opponent lose life is preferred.</li>
 *   <li><b>Feasibility.</b> A cycle is started only when a round of it can be played from what the player has now:
 *       the round is played out on the resources (mana in the pool and from untapped lands and rocks, tokens, +1/+1
 *       counters that can be spared), one step at a time, each step paid from what the steps before it left. A cycle
 *       that can't start yet waits, and is looked at again when those resources change; nothing is measured again.</li>
 *   <li><b>Demand.</b> A draining cycle is run until every opponent is dead. A cycle that only makes mana is run while
 *       a spell in hand needs more mana than the player has, and stops when it has enough. A cycle that grows the board
 *       is run a bounded number of times ({@link #BOUNDED_CYCLES}): no outlet is known, so it does not go on forever.</li>
 *   <li><b>Finite conversions.</b> Without a cycle, the abilities can still turn what is left over into damage: when
 *       the normal AI has nothing more to do in its main phase, mana is spent on drains, and tokens and counters are
 *       used only as far as the sequence gives them back (Ghave and a drain without the Altar: each mana is a life).
 *       Everything is spent, the counters too, when that kills an opponent.</li>
 *   <li><b>Execute.</b> Each step is one ordinary activation, chosen when the stack is empty in the player's own main
 *       phase, so every trigger resolves and every opponent gets priority in between. A step that can't be paid for
 *       (the board was disrupted) puts the plan back to waiting; after {@link #MAX_STALLS} of those in a turn the
 *       engine leaves the turn to the normal AI.</li>
 * </ol>
 * Costs considered: generic mana, removing +1/+1 counters, sacrificing creatures. Abilities that tap, need coloured
 * mana, have X or other targets than a creature for a +1/+1 counter are left out, so nothing found here depends on
 * resources the measurement does not track.
 */
final class ResourceEngine {
    static final int MAX_REPEAT = 3;
    static final int BOUNDED_CYCLES = 8;
    /** Steps per turn, well under the tournament's 500 actions per turn. */
    static final int MAX_STEPS_PER_TURN = 300;
    /** Plans that stop because a step can't be paid, per turn, before the engine leaves the turn alone. */
    static final int MAX_STALLS = 3;
    /** The longest finite sequence looked at. */
    static final int MAX_FINITE_STEPS = 200;

    /** What one activation changes: floating mana, the player's creatures, +1/+1 counters on them, life. */
    record Delta(int mana, int creatures, int counters, int oppLoss, int ownLife) {
        Delta plus(Delta d, int n) {
            return new Delta(mana + n * d.mana, creatures + n * d.creatures, counters + n * d.counters, oppLoss + n * d.oppLoss, ownLife + n * d.ownLife);
        }

        boolean usesNothing() {
            return mana >= 0 && creatures >= 0 && counters >= 0 && ownLife >= 0;
        }

        boolean gains() {
            return oppLoss > 0 || mana > 0 || creatures > 0 || counters > 0;
        }
    }

    /** What an activation needs to be played: generic mana, +1/+1 counters removed, creatures sacrificed. */
    record Need(int mana, int counters, int sacrifices) {
    }

    /** Resources at hand: mana (pool and untapped sources), tokens to sacrifice, +1/+1 counters that can be spared. */
    record Res(int mana, int tokens, int counters) {
        boolean covers(Need n) {
            return mana >= n.mana && tokens >= n.sacrifices && counters >= n.counters;
        }

        Res after(Delta d) {
            return new Res(mana + d.mana, tokens + d.creatures, counters + d.counters);
        }
    }

    record Engine(SpellAbility sa, Delta delta, Need need) {
        boolean drains() {
            return delta.oppLoss > 0;
        }

        boolean makes() {
            return delta.creatures > 0;
        }
    }

    /** A cycle: how many times each engine ability is played per round, and what the round gains. */
    record Cycle(List<Engine> engines, int[] counts, Delta net) {
        int size() {
            int n = 0;
            for (int c : counts) {
                n += c;
            }
            return n;
        }
    }

    private final Player ai;
    private String measuredFor;
    private List<Engine> engines = List.of();
    /** The cycles of the current measurement, the best first. */
    private List<Cycle> options = List.of();
    private Cycle cycle;
    private int[] left;
    private int cyclesLeft;
    /** The mana the pool should hold for a mana cycle to stop, 0 when the cycle is not run for mana. */
    private int manaTarget;
    private int turn = -1;
    private int stepsThisTurn;
    private int stallsThisTurn;
    /** The resources for which no cycle could start: nothing is looked at again until they change. */
    private String waitingFor;
    /** Opponents' total life when the current round started, to check that a draining round drained. */
    private int oppLifeAtRoundStart;
    /** The resources at the first finite conversion of the turn: spare play never ends below them. */
    private Res finiteBase;

    /** What was measured and played, for tests and diagnostics. */
    final List<String> notes = new ArrayList<>();

    /** Diagnostics: how often the engine measured, and how long the measuring and the planning took. */
    static final java.util.concurrent.atomic.LongAdder COPIES = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder MEASURE_NANOS = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder GATE_NANOS = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder PLAN_NANOS = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder GATE_CALLS = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder MEASURES = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder COPY_NANOS = new java.util.concurrent.atomic.LongAdder();

    /** The engines' cost so far in this JVM (all games, all threads), or null when no engine ever looked at a board. */
    static String costSummary() {
        if (GATE_CALLS.sum() == 0) {
            return null;
        }
        return String.format(java.util.Locale.ROOT,
                "gate %d calls %.1f ms; %d measurements, %d copies (copying %.1f ms, measuring in all %.1f ms); planning %.1f ms",
                GATE_CALLS.sum(), GATE_NANOS.sum() / 1e6, MEASURES.sum(), COPIES.sum(), COPY_NANOS.sum() / 1e6,
                MEASURE_NANOS.sum() / 1e6, PLAN_NANOS.sum() / 1e6);
    }

    ResourceEngine(Player ai) {
        this.ai = ai;
    }

    private boolean ownMainWithEmptyStack() {
        final Game game = ai.getGame();
        return !game.isGameOver() && game.getStack().isEmpty() && game.getPhaseHandler().isPlayerTurn(ai)
                && (game.getPhaseHandler().is(PhaseType.MAIN1) || game.getPhaseHandler().is(PhaseType.MAIN2));
    }

    private void newTurnCheck() {
        final int t = ai.getGame().getPhaseHandler().getTurn();
        if (t != turn) {
            turn = t;
            stepsThisTurn = 0;
            stallsThisTurn = 0;
            cycle = null;
            waitingFor = null;
            finiteBase = null;
            // measured again each turn: what an ability does can depend on things the signature leaves out (how many
            // creatures there are, for a counter on each creature), and a turn is as long as a measurement may age
            measuredFor = null;
        }
    }

    /**
     * The engines of the board as it is: measured again only when the permanents changed. Empty when the board has
     * nothing that could make an engine.
     */
    private List<Engine> engines() {
        final long t0 = System.nanoTime();
        final List<SpellAbility> candidates = candidates();
        final String sig = candidates.isEmpty() ? "" : signature(ai.getGame(), candidates);
        GATE_NANOS.add(System.nanoTime() - t0);
        GATE_CALLS.increment();
        if (candidates.isEmpty()) {
            measuredFor = "";
            engines = List.of();
            options = List.of();
            cycle = null;
            return engines;
        }
        if (!sig.equals(measuredFor)) {
            measuredFor = sig;
            final long t1 = System.nanoTime();
            MEASURES.increment();
            engines = measure(candidates);
            MEASURE_NANOS.add(System.nanoTime() - t1);
            reuses = 0;
            options = findCycles(engines);
            cycle = null;
            waitingFor = null;
        } else if (VERIFY && Integer.bitCount(++reuses) == 1) {
            verify(candidates);
        }
        return engines;
    }

    /** The next activation of a cycle, or null to leave the decision to the normal AI. */
    SpellAbility next() {
        if (!ownMainWithEmptyStack()) {
            return null;
        }
        newTurnCheck();
        if (stallsThisTurn >= MAX_STALLS || stepsThisTurn >= MAX_STEPS_PER_TURN) {
            return null;
        }
        if (engines().isEmpty() || options.isEmpty()) {
            return null;
        }
        final long t0 = System.nanoTime();
        try {
            return nextOfCycle();
        } finally {
            PLAN_NANOS.add(System.nanoTime() - t0);
        }
    }

    private SpellAbility nextOfCycle() {
        if (cycle == null) {
            final Res have = available();
            final String key = have + "|" + manaDemand();
            if (key.equals(waitingFor)) {
                return null; // the same resources as when nothing could start
            }
            final int demand = manaDemand();
            // drains first (the options are in that order); with a spell waiting for mana, a cycle that makes mana
            // before one that only grows the board
            for (int pass = 0; pass < 2 && cycle == null; pass++) {
                for (Cycle c : options) {
                    final boolean manaFirst = pass == 0 && demand > 0 && c.net.oppLoss == 0;
                    if (manaFirst && c.net.mana <= 0) {
                        continue;
                    }
                    if (demanded(c, demand) && feasible(c, have)) {
                        start(c, demand);
                        break;
                    }
                }
            }
            if (cycle == null) {
                if (waitingFor == null) {
                    note("waiting: no cycle can start with " + have + " (best: " + describe(options.get(0)) + ")");
                }
                waitingFor = key;
                return null;
            }
        }
        if (roundDone()) {
            if (cycle.net.oppLoss > 0 && oppLife() >= oppLifeAtRoundStart) {
                stallsThisTurn = MAX_STALLS;
                return stop("dropped: a draining round drained nothing");
            }
            if (manaTarget > 0 ? manaDemand() == 0 : --cyclesLeft <= 0) {
                return stop("done");
            }
            startRound();
        }
        final SpellAbility step = nextStep();
        if (step == null) {
            stallsThisTurn++;
            waitingFor = null;
            return stop("stalled: no step of the round can be paid for with " + available());
        }
        stepsThisTurn++;
        if (manaTarget > 0) {
            holdColorsFor(demandFor);
        }
        return step;
    }

    private void start(Cycle c, int demand) {
        cycle = c;
        waitingFor = null;
        manaTarget = 0;
        if (c.net.oppLoss > 0) {
            cyclesLeft = Integer.MAX_VALUE;
        } else if (c.net.mana > 0 && demand > 0) {
            // as much mana as the spell is missing, and no more: the pool empties at the end of the phase
            manaTarget = Math.min(ai.getManaPool().totalMana() + demand, 1000);
            cyclesLeft = Integer.MAX_VALUE;
        } else {
            cyclesLeft = BOUNDED_CYCLES;
        }
        startRound();
        note("cycle " + describe(c) + (manaTarget > 0 ? ", for " + manaTarget + " mana" : ""));
    }

    private SpellAbility stop(String why) {
        note(why);
        cycle = null;
        return null;
    }

    /** A cycle is worth running when it drains, grows the board, or makes mana that a spell in hand needs. */
    private static boolean demanded(Cycle c, int manaDemand) {
        return c.net.oppLoss > 0 || c.net.creatures > 0 || c.net.counters > 0 || (c.net.mana > 0 && manaDemand > 0);
    }

    /**
     * The mana missing for the most expensive spell in hand that the player can't cast now: its mana value, for an X
     * spell plus X as large as the smallest opponent's life. 0 when every spell in hand can be paid for.
     */
    int manaDemand() {
        final int have = available().mana;
        int worst = 0;
        demandFor = null;
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (c.isLand()) {
                continue;
            }
            final ManaCost mc = c.getManaCost();
            int need = c.getCMC();
            if (mc != null && mc.countX() > 0) {
                need += mc.countX() * Math.max(1, minOppLife());
            }
            if (need - have > worst) {
                worst = need - have;
                demandFor = c;
            }
        }
        return worst;
    }

    /** The spell {@link #manaDemand()} found short of mana (null when none is). */
    private Card demandFor;

    /**
     * While a cycle makes mana for a spell, the spell's colored mana is kept: one untapped source of each colored
     * symbol is held back from paying the cycle's steps (the cycle makes colorless mana; its generic costs would
     * otherwise tap the Swamps an {X}{B}{B} spell needs). Forge's own reservation, cleared when the AI next chooses a
     * spell by its own rules, which is when the cycle is done.
     */
    private void holdColorsFor(Card spell) {
        if (spell == null || spell.getManaCost() == null) {
            return;
        }
        final java.util.Set<Card> held = new java.util.HashSet<>();
        for (forge.card.mana.ManaCostShard shard : spell.getManaCost()) {
            final byte mask = shard.getColorMask();
            if (mask == 0) {
                continue;
            }
            for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
                if (c.isTapped() || held.contains(c) || c.getManaAbilities().isEmpty()) {
                    continue;
                }
                boolean fits = false;
                for (byte color : MagicColor.WUBRG) {
                    if ((mask & color) != 0 && c.canProduceColorMana(java.util.Set.of(MagicColor.toLongString(color)))) {
                        fits = true;
                        break;
                    }
                }
                if (fits) {
                    held.add(c);
                    forge.ai.AiCardMemory.rememberCard(ai, c, forge.ai.AiCardMemory.MemorySet.HELD_MANA_SOURCES_FOR_NEXT_SPELL);
                    break;
                }
            }
        }
    }

    // ---- resources -----------------------------------------------------------------------------------------------

    /**
     * Mana in the pool and from untapped permanents whose mana abilities cost nothing but a tap (sacrifice mana is a
     * step of an engine, not a source); tokens; +1/+1 counters, less one on each creature that would die without it.
     */
    Res available() {
        int mana = ai.getManaPool().totalMana();
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.isTapped()) {
                continue;
            }
            int best = 0;
            for (SpellAbility ma : c.getManaAbilities()) {
                if (sacrifices(ma) || ma.getPayCosts() == null || ma.getPayCosts().getTotalMana().getCMC() > 0) {
                    continue;
                }
                ma.setActivatingPlayer(ai);
                if (ma.checkRestrictions(ai) && ma.canPlay()) {
                    best = Math.max(best, ma.amountOfManaGenerated(true));
                }
            }
            mana += best;
        }
        int tokens = 0;
        int counters = 0;
        for (Card c : ai.getCreaturesInPlay()) {
            if (c.isToken()) {
                tokens++;
            }
            final int n = c.getCounters(CounterEnumType.P1P1);
            counters += n > 0 && c.getNetToughness() - n <= 0 ? n - 1 : n;
        }
        return new Res(mana, tokens, counters);
    }

    /**
     * Whether a round of the cycle can be played from {@code have}: each step, in the cycle's order, as soon as what
     * the steps before it left covers it.
     */
    static boolean feasible(Cycle c, Res have) {
        final int[] left = c.counts.clone();
        Res r = have;
        for (int step = 0, total = c.size(); step < total; step++) {
            int pick = -1;
            for (int i = 0; i < left.length; i++) {
                if (left[i] > 0 && r.covers(c.engines.get(i).need)) {
                    pick = i;
                    break;
                }
            }
            if (pick < 0) {
                return false;
            }
            left[pick]--;
            r = r.after(c.engines.get(pick).delta);
        }
        return true;
    }

    private void startRound() {
        left = cycle.counts.clone();
        oppLifeAtRoundStart = oppLife();
    }

    private boolean roundDone() {
        for (int l : left) {
            if (l > 0) {
                return false;
            }
        }
        return true;
    }

    /** The first ability of the round, in the cycle's order, with plays left that the resources and the game allow now. */
    private SpellAbility nextStep() {
        final Res have = available();
        for (int i = 0; i < cycle.engines.size(); i++) {
            if (left[i] > 0 && have.covers(cycle.engines.get(i).need) && playable(cycle.engines.get(i).sa)) {
                left[i]--;
                return cycle.engines.get(i).sa;
            }
        }
        return null;
    }

    private boolean playable(SpellAbility sa) {
        if (!sa.getHostCard().isInPlay() || !ai.equals(sa.getHostCard().getController())) {
            return false;
        }
        sa.setActivatingPlayer(ai);
        if (sacrifices(sa) && !hasToken()) {
            return false; // a sacrifice is only made with a token to give
        }
        // checkRestrictions: statics such as Linvala, Keeper of Silence ("can't be activated"), which canPlay() leaves out
        return aim(sa) && sa.checkRestrictions(ai) && sa.canPlay()
                && (sa.isManaAbility() ? sa.getPayCosts().canPay(sa, ai, false) : ComputerUtilCost.canPayCost(sa, ai, false));
    }

    private boolean hasToken() {
        for (Card c : ai.getCreaturesInPlay()) {
            if (c.isToken()) {
                return true;
            }
        }
        return false;
    }

    private int oppLife() {
        int sum = 0;
        for (Player o : ai.getOpponents()) {
            if (!o.hasLost()) {
                sum += o.getLife();
            }
        }
        return sum;
    }

    private int minOppLife() {
        int min = Integer.MAX_VALUE;
        for (Player o : ai.getOpponents()) {
            if (!o.hasLost()) {
                min = Math.min(min, o.getLife());
            }
        }
        return min == Integer.MAX_VALUE ? 0 : min;
    }

    // ---- finite conversions ---------------------------------------------------------------------------------------

    /**
     * When the normal AI has nothing more to play in its main phase: the next step of a finite sequence that turns
     * what is left over into damage, or null. Mana is spent freely; tokens and counters only as far as the sequence
     * gives them back by its end, unless the sequence kills an opponent, which may spend them.
     */
    SpellAbility finite() {
        if (!ownMainWithEmptyStack()) {
            return null;
        }
        newTurnCheck();
        if (stallsThisTurn >= MAX_STALLS || stepsThisTurn >= MAX_STEPS_PER_TURN || engines().isEmpty()) {
            return null;
        }
        final long t0 = System.nanoTime();
        try {
            final Res have = available();
            if (finiteBase == null) {
                finiteBase = have;
            }
            final List<Engine> plan = finitePlan(engines, have, finiteBase, minOppLife());
            if (plan.isEmpty()) {
                return null;
            }
            // spare mana is spare only after combat: in the first main phase the normal AI keeps mana for combat
            // tricks and its second main phase, and a conversion that doesn't kill would spend it
            if (ai.getGame().getPhaseHandler().getPhase() != PhaseType.MAIN2
                    && plan.stream().mapToInt(e -> e.delta.oppLoss).sum() < minOppLife()) {
                return null;
            }
            final SpellAbility sa = plan.get(0).sa;
            if (!playable(sa)) {
                stallsThisTurn++;
                note("stalled: finite step " + sa.getHostCard().getName() + " can't be played with " + have);
                return null;
            }
            if (stepsThisTurn == 0 || notes.isEmpty() || !notes.get(notes.size() - 1).startsWith("finite")) {
                note("finite: " + plan.size() + " steps from " + have);
            }
            stepsThisTurn++;
            return sa;
        } finally {
            PLAN_NANOS.add(System.nanoTime() - t0);
        }
    }

    /**
     * A finite sequence from {@code have}: a draining step whenever one can be paid, else a step that makes a creature
     * when a draining step needs one to sacrifice. Of that sequence, the longest beginning that drains and ends with
     * at least the tokens and counters of {@code base}; or all of it, when it drains {@code lethal} or more.
     */
    static List<Engine> finitePlan(List<Engine> engines, Res have, Res base, int lethal) {
        final List<Engine> seq = new ArrayList<>();
        final List<Res> states = new ArrayList<>();
        final List<Integer> drained = new ArrayList<>();
        boolean needsFodder = false;
        for (Engine e : engines) {
            needsFodder |= e.drains() && e.need.sacrifices > 0;
        }
        Res r = have;
        int drain = 0;
        for (int i = 0; i < MAX_FINITE_STEPS; i++) {
            Engine pick = null;
            for (Engine e : engines) {
                if (e.drains() && r.covers(e.need) && (pick == null || betterDrain(e, pick))) {
                    pick = e;
                }
            }
            if (pick == null && needsFodder && r.tokens == 0) {
                for (Engine e : engines) {
                    if (e.makes() && r.covers(e.need) && (pick == null || e.delta.creatures > pick.delta.creatures)) {
                        pick = e;
                    }
                }
            }
            if (pick == null) {
                break;
            }
            r = r.after(pick.delta);
            drain += pick.delta.oppLoss;
            seq.add(pick);
            states.add(r);
            drained.add(drain);
        }
        if (lethal > 0 && drain >= lethal) {
            return seq;
        }
        for (int k = seq.size() - 1; k >= 0; k--) {
            final Res s = states.get(k);
            if (drained.get(k) > 0 && s.tokens >= base.tokens && s.counters >= base.counters) {
                return seq.subList(0, k + 1);
            }
        }
        return List.of();
    }

    /** The drain that spends no counters and no mana goes first, then the most drain per mana. */
    private static boolean betterDrain(Engine a, Engine b) {
        if ((a.need.counters == 0) != (b.need.counters == 0)) {
            return a.need.counters == 0;
        }
        return a.delta.oppLoss * Math.max(1, b.need.mana) > b.delta.oppLoss * Math.max(1, a.need.mana);
    }

    // ---- gate --------------------------------------------------------------------------------------------------

    /**
     * The player's abilities that could take part in an engine, or nothing when no ability sacrifices a creature or
     * none makes creatures or counters.
     */
    private List<SpellAbility> candidates() {
        final List<SpellAbility> out = new ArrayList<>();
        boolean sacrifices = false;
        boolean makes = false;
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            for (SpellAbility sa : c.getAllSpellAbilities()) {
                if (!sa.isActivatedAbility() || sa.isSpell() || !usableCost(sa)) {
                    continue;
                }
                final ApiType api = sa.getApi();
                final boolean mana = sa.isManaAbility();
                final boolean token = api == ApiType.Token;
                final boolean counter = api == ApiType.PutCounter && "P1P1".equals(sa.getParam("CounterType"));
                if (!mana && !token && !counter) {
                    continue;
                }
                if (sa.getSubAbility() != null || (sa.usesTargeting() && !counter)) {
                    continue;
                }
                if (sa.getRestrictions() != null && sa.getRestrictions().getLimitToCheck() != null) {
                    continue; // once per turn and the like: not repeatable
                }
                boolean sac = false;
                for (CostPart p : sa.getPayCosts().getCostParts()) {
                    sac |= p instanceof CostSacrifice cs && !cs.payCostFromSource();
                }
                if (mana && !sac) {
                    continue; // lands and rocks: the normal payment uses them
                }
                sacrifices |= sac;
                makes |= token || counter;
                out.add(sa);
            }
        }
        if (!sacrifices || !makes) {
            out.clear();
        }
        return out;
    }

    /** Generic mana, +1/+1 counters removed and creatures sacrificed; nothing else. */
    private static boolean usableCost(SpellAbility sa) {
        final Cost cost = sa.getPayCosts();
        if (cost == null) {
            return false;
        }
        for (CostPart p : cost.getCostParts()) {
            if (p instanceof CostPartMana m) {
                final ManaCost mc = m.getMana();
                if (mc.countX() > 0 || !mc.isPureGeneric()) {
                    return false;
                }
            } else if (p instanceof CostRemoveCounter rc) {
                if (rc.counter == null || !rc.counter.is(CounterEnumType.P1P1)) {
                    return false;
                }
            } else if (p instanceof CostSacrifice cs) {
                if (cs.payCostFromSource() || !cs.getType().contains("Creature")) {
                    return false;
                }
            } else {
                return false;
            }
        }
        return true;
    }

    /** What the ability's cost asks for, read from the cost. */
    static Need need(SpellAbility sa) {
        int mana = 0;
        int counters = 0;
        int sacrifices = 0;
        for (CostPart p : sa.getPayCosts().getCostParts()) {
            if (p instanceof CostPartMana m) {
                mana += m.getMana().getCMC();
            } else if (p instanceof CostRemoveCounter rc) {
                counters += Math.max(1, rc.getAbilityAmount(sa));
            } else if (p instanceof CostSacrifice cs) {
                sacrifices += Math.max(1, cs.getAbilityAmount(sa));
            }
        }
        return new Need(mana, counters, sacrifices);
    }

    /** A +1/+1 counter ability is aimed at the creature with the most of them (the one that feeds the next round). */
    private boolean aim(SpellAbility sa) {
        if (!sa.usesTargeting()) {
            return true;
        }
        sa.resetTargets();
        Card best = null;
        for (Card c : ai.getCreaturesInPlay()) {
            if (sa.canTarget(c) && (best == null || c.getCounters(CounterEnumType.P1P1) > best.getCounters(CounterEnumType.P1P1))) {
                best = c;
            }
        }
        if (best == null) {
            return false;
        }
        sa.getTargets().add(best);
        return true;
    }

    /**
     * What a measurement depends on: the candidate abilities' own cards, and every permanent (anyone's) that has a
     * trigger, a static ability or a replacement effect, which is how another card can change what an ability does
     * (Doubling Season, Mirkwood Bats, Torpor Orb). By card id, so a card that left and came back is a new one. A
     * permanent with none of these (a basic land, a vanilla creature) can't change a measurement, and its coming or
     * going no longer measures the board again. Tokens: only whether there are any (fodder for the measurement).
     */
    private static String signature(Game game, List<SpellAbility> candidates) {
        final List<Integer> ids = new ArrayList<>();
        int tokens = 0;
        for (SpellAbility sa : candidates) {
            ids.add(sa.getHostCard().getId());
        }
        for (Card c : game.getCardsIn(ZoneType.Battlefield)) {
            if (c.isToken()) {
                tokens++;
            } else if (!c.getTriggers().isEmpty() || !c.getStaticAbilities().isEmpty() || !c.getReplacementEffects().isEmpty()) {
                ids.add(c.getId());
            }
        }
        ids.sort(null);
        final StringBuilder sb = new StringBuilder();
        int last = -1;
        for (int id : ids) {
            if (id != last) {
                sb.append(id).append(';');
                last = id;
            }
        }
        // a board with no token yet can't sacrifice one: measure again once there are some
        return sb.append(tokens > 0 ? "tokens" : "no tokens").toString();
    }

    // ---- measure -----------------------------------------------------------------------------------------------

    /**
     * Measures the abilities that make creatures first, then the ones that sacrifice: those are measured after the
     * best maker has made fodder in the same copy (and only their own change is kept), so a board with no token yet
     * still shows what the sacrifice would do, and the copy never pays with a creature the real game would keep.
     */
    private List<Engine> measure(List<SpellAbility> candidates) {
        final List<Engine> out = new ArrayList<>();
        Engine maker = null;
        for (SpellAbility sa : candidates) {
            if (sacrifices(sa)) {
                continue;
            }
            final Engine e = measured(sa, null);
            if (e != null && e.delta.creatures > 0 && (maker == null || e.delta.creatures > maker.delta.creatures)) {
                maker = e;
            }
        }
        for (SpellAbility sa : candidates) {
            if (sacrifices(sa)) {
                measured(sa, maker == null ? null : maker.sa);
            }
        }
        for (SpellAbility sa : candidates) {
            final Engine e = byAbility.get(sa);
            if (e != null) {
                out.add(e);
            }
        }
        return out;
    }

    private final Map<SpellAbility, Engine> byAbility = new HashMap<>();

    /**
     * {@code -Dbench.engines.verify=true}: an audit of the signature. Each time a board's measurement is used again
     * (the signature unchanged), the board is measured anew at doubling intervals (the 1st, 2nd, 4th, ... reuse), and
     * any ability whose change differs is reported: the signature then missed something the measurement depends on.
     */
    static final boolean VERIFY = Boolean.getBoolean("bench.engines.verify");
    static final java.util.concurrent.atomic.LongAdder VERIFY_DIFFS = new java.util.concurrent.atomic.LongAdder();
    private int reuses;

    private void verify(List<SpellAbility> candidates) {
        final Map<SpellAbility, Engine> saved = new HashMap<>(byAbility);
        final List<String> savedNotes = new ArrayList<>(notes);
        final List<Engine> fresh;
        try {
            fresh = measure(candidates);
        } finally {
            byAbility.clear();
            byAbility.putAll(saved);
            notes.clear();
            notes.addAll(savedNotes);
        }
        final Map<String, Delta> a = new java.util.TreeMap<>();
        final Map<String, Delta> b = new java.util.TreeMap<>();
        engines.forEach(e -> a.put(e.sa.getHostCard() + " " + e.sa.getDescription(), e.delta));
        fresh.forEach(e -> b.put(e.sa.getHostCard() + " " + e.sa.getDescription(), e.delta));
        if (!a.equals(b)) {
            VERIFY_DIFFS.increment();
            System.err.println("[engine verify] reused " + a + " != fresh " + b + " on " + ai.getCardsIn(ZoneType.Battlefield));
        }
    }



    private Engine measured(SpellAbility sa, SpellAbility prep) {
        sa.setActivatingPlayer(ai);
        Delta d = aim(sa) ? measureOne(sa, prep) : null;
        notes.add("measured " + sa.getHostCard().getName() + " [" + sa.getDescription() + "]: " + d);
        final Engine e = d == null ? null : new Engine(sa, d, need(sa));
        if (e == null) {
            byAbility.remove(sa);
        } else {
            byAbility.put(sa, e);
        }
        return e;
    }

    static boolean sacrifices(SpellAbility sa) {
        if (sa.getPayCosts() == null) {
            return false;
        }
        for (CostPart p : sa.getPayCosts().getCostParts()) {
            if (p instanceof CostSacrifice) {
                return true;
            }
        }
        return false;
    }

    /**
     * Plays the ability once in a copy of the game, paid from floating mana, and returns what changed. With
     * {@code prep}, that ability is played first in the copy (to make fodder) and only the second play is measured.
     */
    private Delta measureOne(SpellAbility sa, SpellAbility prep) {
        // The copy's AI decisions (token choices, payment) draw random numbers. They come from a stream of their own,
        // so that measuring leaves the game's stream where it was: a board the engine has nothing to do on plays out
        // exactly as with the engine off.
        final Random game = MyRandom.getRandom();
        MyRandom.setRandom(new Random(MEASURE_SEED));
        try {
            return measureInCopy(sa, prep);
        } catch (RuntimeException e) {
            // Fails closed: a game the copier can't copy leaves the ability unmeasured, and the normal AI decides.
            // The measurement only touches the copy, so the real game is as it was.
            notes.add("copy failed: " + e);
            return null;
        } finally {
            MyRandom.setRandom(game);
        }
    }

    private static final long MEASURE_SEED = 0x5EED;

    private Delta measureInCopy(SpellAbility sa, SpellAbility prep) {
        final long t0 = System.nanoTime();
        COPIES.increment();
        final GameSimulator sim = new GameSimulator(ai.getGame(), ai);
        COPY_NANOS.add(System.nanoTime() - t0);
        final Player p = sim.getSimulatedAiPlayer();
        if (prep != null) {
            prep.setActivatingPlayer(ai);
            addFloating(p, prep);
            if (!aim(prep) || !sim.applySpellAbility(prep, true)) {
                return null;
            }
        }
        addFloating(p, sa);
        final int[] before = snapshot(p);
        if (!sim.applySpellAbility(sa, true)) {
            return null;
        }
        final int[] after = snapshot(p);
        // the mana that paid for it was added for the measurement: the cost is what it took out of the pool
        return new Delta(after[0] - before[0], after[1] - before[1], after[2] - before[2], oppLoss(before, after), after[3] - before[3]);
    }

    /** Floating colourless mana for the ability's generic cost, so the copy pays from the pool and sacrifices nothing for mana. */
    private static void addFloating(Player p, SpellAbility sa) {
        final int generic = sa.getPayCosts().getTotalMana().getCMC();
        final Card source = p.getCardsIn(ZoneType.Battlefield).isEmpty() ? null : p.getCardsIn(ZoneType.Battlefield).getFirst();
        for (int i = 0; i < generic; i++) {
            p.getManaPool().addMana(new Mana((byte) MagicColor.COLORLESS, source, null, p));
        }
    }

    /**
     * Floating mana, creatures, +1/+1 counters on them, own life, then each opponent's life (in seat order; -1 for one
     * who has lost).
     */
    static int[] snapshot(Player p) {
        int creatures = 0;
        int counters = 0;
        for (Card c : p.getCreaturesInPlay()) {
            creatures++;
            counters += c.getCounters(CounterEnumType.P1P1);
        }
        final List<Player> seats = p.getGame().getRegisteredPlayers();
        final int[] out = new int[4 + seats.size()];
        out[0] = p.getManaPool().totalMana();
        out[1] = creatures;
        out[2] = counters;
        out[3] = p.getLife();
        for (int i = 0; i < seats.size(); i++) {
            final Player o = seats.get(i);
            out[4 + i] = o == p || !o.isOpponentOf(p) ? 0 : o.hasLost() ? -1 : o.getLife();
        }
        return out;
    }

    /**
     * The life every opponent lost: the smallest loss among the opponents alive before the play, one who lost the game
     * counting as having lost all of it. (Not the change of the smallest life total: when the play kills the opponent
     * with the least life, that total jumps up to the next one's, and a lethal drain read as a gain.)
     */
    static int oppLoss(int[] before, int[] after) {
        int min = Integer.MAX_VALUE;
        for (int i = 4; i < before.length; i++) {
            if (before[i] <= 0) {
                continue; // not an opponent, or already out
            }
            min = Math.min(min, before[i] - Math.max(after[i], 0));
        }
        return min == Integer.MAX_VALUE ? 0 : min;
    }

    // ---- cycle -------------------------------------------------------------------------------------------------

    /**
     * The combinations of up to {@link #MAX_REPEAT} plays of each ability whose net uses nothing up and gains
     * something, the best first: drains first (more drain per play), then the fewest plays. Each ability's order in
     * the round is by the creatures it makes, then the mana: makers before the sacrifices that need them.
     */
    static List<Cycle> findCycles(List<Engine> engines) {
        final int n = Math.min(engines.size(), 7); // 4^7 = 16,384 combinations at most
        if (n == 0) {
            return List.of();
        }
        final List<Engine> es = new ArrayList<>(engines.subList(0, n));
        es.sort(Comparator.comparingInt((Engine e) -> -e.delta.creatures).thenComparingInt(e -> -e.delta.mana));
        final int[] counts = new int[n];
        final List<Cycle> all = new ArrayList<>();
        while (true) {
            int i = 0;
            while (i < n && ++counts[i] > MAX_REPEAT) {
                counts[i] = 0;
                i++;
            }
            if (i == n) {
                break;
            }
            Delta net = new Delta(0, 0, 0, 0, 0);
            for (int k = 0; k < n; k++) {
                net = net.plus(es.get(k).delta, counts[k]);
            }
            if (!net.usesNothing() || !net.gains()) {
                continue;
            }
            all.add(new Cycle(es, counts.clone(), net));
        }
        all.sort((a, b) -> better(a, b) ? -1 : better(b, a) ? 1 : 0);
        return all.size() > 16 ? List.copyOf(all.subList(0, 16)) : all;
    }

    /** The best cycle, or null (for tests). */
    static Cycle findCycle(List<Engine> engines) {
        final List<Cycle> all = findCycles(engines);
        return all.isEmpty() ? null : all.get(0);
    }

    private static boolean better(Cycle a, Cycle b) {
        final double da = (double) a.net.oppLoss / a.size();
        final double db = (double) b.net.oppLoss / b.size();
        if (da != db) {
            return da > db;
        }
        return a.size() < b.size();
    }

    static String describe(Cycle c) {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < c.engines.size(); i++) {
            if (c.counts[i] > 0) {
                sb.append(c.counts[i]).append("x ").append(c.engines.get(i).sa.getHostCard().getName()).append(", ");
            }
        }
        return sb.append("net ").append(c.net).toString();
    }

    static Map<String, Integer> counts(Cycle c) {
        final Map<String, Integer> m = new HashMap<>();
        for (int i = 0; i < c.engines.size(); i++) {
            m.merge(c.engines.get(i).sa.getHostCard().getName(), c.counts[i], Integer::sum);
        }
        return m;
    }

    private void note(String what) {
        notes.add(what);
        if (TRACE) {
            System.err.println("[engine] " + ai.getName() + " turn " + ai.getGame().getPhaseHandler().getTurn() + ": " + what);
        }
    }

    /** {@code -Dbench.engines.trace=true}: plans started, finished, waiting and dropped go to standard error. */
    private static final boolean TRACE = Boolean.getBoolean("bench.engines.trace");
}
