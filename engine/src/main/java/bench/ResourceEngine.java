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
 * Repeatable resource engines on a player's own board: activated abilities that turn mana, +1/+1 counters and
 * creatures into one another, and the triggers that make opponents lose life along the way (Ghave, Guru of Spores
 * with Ashnod's Altar and Doubling Season; a drain such as Mirkwood Bats or Blood Artist).
 * <p>
 * Forge's AI judges each activation on its own. It turns Ghave's counters into Saprolings, but it never sacrifices a
 * token to Ashnod's Altar for mana outside of paying for a spell, and it never sees that three abilities together make
 * more than they cost. This class looks for such a combination and plays it, one real activation at a time:
 * <ol>
 *   <li><b>Gate.</b> Only a board where the player has an ability that sacrifices a creature and an ability that makes
 *       creatures or counters is looked at further. Everywhere else this costs a scan of the player's permanents.</li>
 *   <li><b>Measure.</b> What each candidate ability does is measured, not derived: it is played in a copy of the game
 *       ({@link GameSimulator}) and the change in floating mana, creatures, +1/+1 counters and every player's life is
 *       read. Doublers, drain triggers and replacement effects are counted by Forge's own rules. The measurement is
 *       redone only when the permanents on the battlefield change.</li>
 *   <li><b>Cycle.</b> A combination of activations (up to {@link #MAX_REPEAT} of each) whose net change uses no
 *       resource up and gains something is a cycle. A cycle that makes every opponent lose life is preferred.</li>
 *   <li><b>Demand.</b> A draining cycle is run until every opponent is dead. Otherwise the cycle is run a bounded
 *       number of times ({@link #BOUNDED_CYCLES}) for the creatures, counters or mana it makes: no outlet is known,
 *       so it builds a board and does not go on forever.</li>
 *   <li><b>Execute.</b> Each step is one ordinary activation, chosen when the stack is empty in the player's own main
 *       phase, so every trigger resolves and every opponent gets priority in between, as in a normal game. If the
 *       next step can't be paid for, or a cycle does not deliver what was measured (the board was disrupted), the
 *       plan is dropped and the normal AI takes over.</li>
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

    record Engine(SpellAbility sa, Delta delta) {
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
    private Cycle cycle;
    private int[] left;
    private int cyclesLeft;
    private int turn = -1;
    private int stepsThisTurn;
    private boolean droppedThisTurn;
    /** Opponents' total life when the current round started, to check that a draining round drained. */
    private int oppLifeAtRoundStart;
    private int roundStepsDone;

    /** What was measured and played, for tests and diagnostics. */
    final List<String> notes = new ArrayList<>();

    ResourceEngine(Player ai) {
        this.ai = ai;
    }

    /** The next activation of a running engine, or null to leave the decision to the normal AI. */
    SpellAbility next() {
        final Game game = ai.getGame();
        if (game.isGameOver() || !game.getStack().isEmpty() || !game.getPhaseHandler().isPlayerTurn(ai)
                || !(game.getPhaseHandler().is(PhaseType.MAIN1) || game.getPhaseHandler().is(PhaseType.MAIN2))) {
            return null;
        }
        final int t = game.getPhaseHandler().getTurn();
        if (t != turn) {
            turn = t;
            stepsThisTurn = 0;
            droppedThisTurn = false;
            cycle = null;
            measuredFor = null;
        }
        if (droppedThisTurn || stepsThisTurn >= MAX_STEPS_PER_TURN) {
            return null;
        }
        final List<SpellAbility> candidates = candidates();
        if (candidates.isEmpty()) {
            cycle = null;
            return null;
        }
        final String sig = signature(game);
        if (!sig.equals(measuredFor)) {
            measuredFor = sig;
            cycle = findCycle(measure(candidates));
            if (cycle == null) {
                return null;
            }
            cyclesLeft = cycle.net.oppLoss > 0 ? Integer.MAX_VALUE : BOUNDED_CYCLES;
            startRound();
            note("cycle " + describe(cycle));
        }
        if (cycle == null) {
            return null;
        }
        if (roundDone()) {
            if (cycle.net.oppLoss > 0 && oppLife() >= oppLifeAtRoundStart) {
                return drop("a draining round drained nothing");
            }
            if (--cyclesLeft <= 0) {
                cycle = null;
                note("done");
                return null;
            }
            startRound();
        }
        final SpellAbility step = nextStep();
        if (step == null) {
            return drop("no step of the round can be paid for");
        }
        stepsThisTurn++;
        roundStepsDone++;
        return step;
    }

    /** {@code -Dbench.engines.trace=true}: plans started, finished and dropped go to standard error as they happen. */
    private static final boolean TRACE = Boolean.getBoolean("bench.engines.trace");

    private void note(String what) {
        notes.add(what);
        if (TRACE) {
            System.err.println("[engine] " + ai.getName() + " turn " + ai.getGame().getPhaseHandler().getTurn() + ": " + what);
        }
    }

    private SpellAbility drop(String why) {
        note("dropped: " + why);
        cycle = null;
        droppedThisTurn = true;
        return null;
    }

    private void startRound() {
        left = cycle.counts.clone();
        oppLifeAtRoundStart = oppLife();
        roundStepsDone = 0;
    }

    private boolean roundDone() {
        for (int l : left) {
            if (l > 0) {
                return false;
            }
        }
        return true;
    }

    /** The first ability of the round, in the cycle's order, that still has plays left and can be played now. */
    private SpellAbility nextStep() {
        for (int i = 0; i < cycle.engines.size(); i++) {
            if (left[i] <= 0) {
                continue;
            }
            final SpellAbility sa = cycle.engines.get(i).sa;
            if (!sa.getHostCard().isInPlay() || !ai.equals(sa.getHostCard().getController())) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (sacrifices(sa) && !hasToken()) {
                continue; // fodder first: a sacrifice is only made with a token to give
            }
            if (!aim(sa) || !sa.canPlay() || !(sa.isManaAbility() ? sa.getPayCosts().canPay(sa, ai, false) : ComputerUtilCost.canPayCost(sa, ai, false))) {
                continue;
            }
            left[i]--;
            return sa;
        }
        return null;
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

    /** The permanents on the battlefield, by name and controller: tokens counted, not listed. */
    private static String signature(Game game) {
        final StringBuilder sb = new StringBuilder();
        final List<String> names = new ArrayList<>();
        int tokens = 0;
        for (Card c : game.getCardsIn(ZoneType.Battlefield)) {
            if (c.isToken()) {
                tokens++;
            } else {
                names.add(c.getController().getId() + ":" + c.getName());
            }
        }
        names.sort(null);
        names.forEach(n -> sb.append(n).append(';'));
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

    private Engine measured(SpellAbility sa, SpellAbility prep) {
        sa.setActivatingPlayer(ai);
        Delta d = aim(sa) ? measureOne(sa, prep) : null;
        notes.add("measured " + sa.getHostCard().getName() + " [" + sa.getDescription() + "]: " + d);
        final Engine e = d == null ? null : new Engine(sa, d);
        if (e == null) {
            byAbility.remove(sa);
        } else {
            byAbility.put(sa, e);
        }
        return e;
    }

    static boolean sacrifices(SpellAbility sa) {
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
        final GameSimulator sim = new GameSimulator(ai.getGame(), ai);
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
        return new Delta(after[0] - before[0], after[1] - before[1], after[2] - before[2], before[3] - after[3], after[4] - before[4]);
    }

    /** Floating colourless mana for the ability's generic cost, so the copy pays from the pool and sacrifices nothing for mana. */
    private static void addFloating(Player p, SpellAbility sa) {
        final int generic = sa.getPayCosts().getTotalMana().getCMC();
        final Card source = p.getCardsIn(ZoneType.Battlefield).isEmpty() ? null : p.getCardsIn(ZoneType.Battlefield).getFirst();
        for (int i = 0; i < generic; i++) {
            p.getManaPool().addMana(new Mana((byte) MagicColor.COLORLESS, source, null, p));
        }
    }

    /** Floating mana, creatures, +1/+1 counters on them, the smallest life among living opponents, own life. */
    private static int[] snapshot(Player p) {
        int creatures = 0;
        int counters = 0;
        for (Card c : p.getCreaturesInPlay()) {
            creatures++;
            counters += c.getCounters(CounterEnumType.P1P1);
        }
        int minOpp = Integer.MAX_VALUE;
        for (Player o : p.getOpponents()) {
            if (!o.hasLost()) {
                minOpp = Math.min(minOpp, o.getLife());
            }
        }
        return new int[] {p.getManaPool().totalMana(), creatures, counters, minOpp == Integer.MAX_VALUE ? 0 : minOpp, p.getLife()};
    }

    // ---- cycle -------------------------------------------------------------------------------------------------

    /**
     * The best combination of up to {@link #MAX_REPEAT} plays of each ability whose net uses nothing up and gains
     * something: drains first (more drain per play), then the fewest plays. Each ability's order in the round is by
     * the creatures it makes, then the mana: makers before the sacrifices that need them.
     */
    static Cycle findCycle(List<Engine> engines) {
        final int n = Math.min(engines.size(), 7); // 4^7 = 16,384 combinations at most
        if (n == 0) {
            return null;
        }
        final List<Engine> es = new ArrayList<>(engines.subList(0, n));
        es.sort(Comparator.comparingInt((Engine e) -> -e.delta.creatures).thenComparingInt(e -> -e.delta.mana));
        final int[] counts = new int[n];
        Cycle best = null;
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
            final Cycle c = new Cycle(es, counts.clone(), net);
            if (best == null || better(c, best)) {
                best = c;
            }
        }
        return best;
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
}
