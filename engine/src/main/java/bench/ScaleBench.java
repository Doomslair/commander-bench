package bench;

import java.util.*;

import forge.StaticData;
import forge.ai.AiAttackController;
import forge.ai.AiBlockController;
import forge.ai.ComputerUtilCard;
import forge.game.*;
import forge.game.card.Card;
import forge.game.card.CardFactory;
import forge.game.card.CardCollection;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.zone.ZoneType;
import forge.item.IPaperCard;
import forge.item.PaperCard;
import forge.util.MyRandom;

/**
 * Board-size scaling benchmark: how the cost of the rules engine's and the AI's common operations grows with the number
 * of permanents on the battlefield.
 * <p>
 * Each board has the same few rules-relevant cards (an anthem, an attack tax, a token doubler, a life-gain trigger, a
 * flyer, deathtouch) plus N plain permanents (half vanilla creatures, half basic lands), split over the four players.
 * The plain permanents interact with nothing, so an operation whose cost grows with N does work for cards that can't
 * matter to its answer. The report gives the time per operation at each N and the growth exponent k in time ~ N^k
 * (log-log fit over N >= 100): k near 0 is constant, 1 linear, 2 quadratic.
 * <p>
 * The board option chooses the plain creatures, to separate the costs of creature count, tokens and ability density
 * (see {@link #BOARDS}).
 */
public final class ScaleBench {
    private ScaleBench() { }

    /** The rules-relevant cards, the same on every board (owner seat, card). */
    static final String[][] RELEVANT = {
        {"0", "Glorious Anthem"}, {"1", "Ghostly Prison"}, {"0", "Doubling Season"}, {"1", "Soul Warden"},
        {"0", "Serra Angel"}, {"1", "Typhoid Rats"}, {"2", "Glorious Anthem"}, {"3", "Propaganda"},
    };
    static final String FILLER_CREATURE = "Grizzly Bears";
    /**
     * The creatures each board is filled with, cycled in order. "tokens" fills with 1/1 Soldier tokens instead.
     * bears: one vanilla creature (the default, the board of the earlier results); mixed: twelve different creatures
     * with common keywords and abilities; pumps: a creature with an activated keyword pump (Pestilent Wolf: {2}{G},
     * gains deathtouch), so the AI's "could it gain a keyword?" checks find something; triggers: a creature with an
     * attack trigger (Blood-Chin Rager), for the combat-trigger scans; lure: creatures that all able blockers must block,
     * by keyword (Prized Unicorn) or through a pump that grants it hidden (Mortipede), for the lure checks; artifacts:
     * artifact creatures and non-creature artifacts (a mana rock, unattached equipment); enchantments: enchantment creatures
     * and creature anthems (Honor of the Pure, Favorable Winds), so the number of continuous effects grows with the board.
     */
    static final Map<String, String[]> BOARDS = new LinkedHashMap<>();
    static {
        BOARDS.put("bears", new String[] {FILLER_CREATURE});
        BOARDS.put("tokens", new String[] {"token:w_1_1_soldier"});
        BOARDS.put("mixed", new String[] {"Grizzly Bears", "Serra Angel", "Typhoid Rats", "Giant Spider", "Hill Giant",
                "Wind Drake", "White Knight", "Craw Wurm", "Vampire Nighthawk", "Llanowar Elves", "Shivan Dragon",
                "Prodigal Sorcerer"});
        BOARDS.put("pumps", new String[] {"Pestilent Wolf"});
        BOARDS.put("triggers", new String[] {"Blood-Chin Rager"});
        BOARDS.put("lure", new String[] {"Prized Unicorn", "Mortipede"});
        BOARDS.put("artifacts", new String[] {"Ornithopter", "Bronze Sable", "Mind Stone", "Myr Sire", "Bonesplitter",
                "Steel Wall"});
        BOARDS.put("enchantments", new String[] {"Savannah Lions", "Honor of the Pure", "Nyxborn Shieldmate",
                "Favorable Winds", "Leafcrown Dryad", "Observant Alseid"});
    }
    static final String FILLER_LAND = "Forest";
    /** The AI block prediction is given this many attackers, whatever the board size. */
    static final int ATTACKERS = 10;
    /** An operation slower than this per run is not timed on larger boards (reported as "-"). */
    static final double MAX_SECONDS_PER_RUN = 30;

    public static final class Row {
        public int permanents;
        public String op;
        public double microsPerOp;
        public int reps;
    }

    interface Op {
        void run();
    }

    public static List<Row> run(TournamentConfig cfg, int[] sizes, double secondsPerOp, String only, String board) throws Exception {
        final String[] fillers = BOARDS.get(board);
        if (fillers == null) {
            throw new IllegalArgumentException("unknown board " + board + "; one of " + BOARDS.keySet());
        }
        List<TournamentRunner.Entrant> ents = TournamentRunner.loadEntrants(cfg);
        List<Row> rows = Collections.synchronizedList(new ArrayList<>());
        Throwable[] failure = new Throwable[1];
        // like a real game, everything runs on a thread of its own inside a GameScope
        Thread t = new Thread(() -> {
            GameScope.begin();
            try {
                Set<String> tooSlow = new HashSet<>();
                for (int n : sizes) {
                    rows.addAll(measure(ents, n, secondsPerOp, tooSlow, only, fillers));
                }
            } catch (Throwable e) {
                failure[0] = e;
            } finally {
                GameScope.end();
            }
        }, "bench-scale");
        t.start();
        t.join();
        if (failure[0] != null) {
            throw new Exception("scale benchmark failed: " + failure[0], failure[0]);
        }
        return rows;
    }

    static List<Row> measure(List<TournamentRunner.Entrant> ents, int n, double secondsPerOp, Set<String> tooSlow, String only,
            String[] fillers) {
        MyRandom.setRandom(new Random(1));
        GoldfishConfig gc = new GoldfishConfig();
        TrialContext ctx = new TrialContext(gc, null, Integer.MAX_VALUE, 1, null, false, PodConfig.defaultPilot());
        ctx.podMode = true;
        List<RegisteredPlayer> players = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            TournamentRunner.Entrant e = ents.get(i % ents.size());
            RegisteredPlayer rp = RegisteredPlayer.forCommander(e.deck);
            BenchLobbyPlayer lp = new BenchLobbyPlayer("P" + (i + 1), BenchLobbyPlayer.Role.FORGE_AI, ctx);
            lp.setAiProfile("Default");
            rp.setPlayer(lp);
            players.add(rp);
        }
        GameRules rules = new GameRules(GameType.Commander);
        rules.setAppliedVariants(EnumSet.of(GameType.Commander));
        Match match = new Match(rules, players, "scale");
        Game game = match.createGame();
        game.setNoGUIUser();
        game.AI_TIMEOUT = 3600;
        List<Player> ps = new ArrayList<>(game.getPlayers());
        for (String[] r : RELEVANT) {
            place(game, ps.get(Integer.parseInt(r[0])), r[1]);
        }
        for (int i = 0; i < n; i++) {
            place(game, ps.get(i % 4), (i / 4) % 2 == 0 ? fillers[(i / 8) % fillers.length] : FILLER_LAND);
        }
        Player active = ps.get(0);
        Player defender = ps.get(1);
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, active, 1);
        game.getAction().checkStaticAbilities();
        int perms = game.getCardsIn(ZoneType.Battlefield).size();

        CardCollection activeCreatures = new CardCollection();
        for (Card c : active.getCreaturesInPlay()) {
            activeCreatures.add(c);
        }
        List<Card> attackers = activeCreatures.subList(0, Math.min(ATTACKERS, activeCreatures.size()));

        Map<String, Op> ops = new LinkedHashMap<>();
        ops.put("rules: recompute static abilities (layers)", () -> game.getAction().checkStaticAbilities());
        ops.put("rules: state-based actions", () -> game.getAction().checkStateEffects(true));
        ops.put("rules: can this creature attack? (one creature)", () -> CombatUtil.canAttack(attackers.get(0), defender));
        ops.put("rules: can this creature block that one? (one pair)",
                () -> CombatUtil.canBlock(attackers.get(0), defender.getCreaturesInPlay().get(0), true));
        ops.put("ai: value of one creature", () -> ComputerUtilCard.evaluateCreature(attackers.get(0)));
        // as in a real game, the combat the AI works on is the game's combat (the phase handler creates it at the
        // beginning of combat; some AI code reads it from the game during the declare-attackers step)
        ops.put("ai: predict blocks against " + ATTACKERS + " attackers", () -> {
            Combat combat = new Combat(active);
            game.getPhaseHandler().setCombat(combat);
            for (Card a : attackers) {
                combat.addAttacker(a, defender);
            }
            new AiBlockController(defender, false).assignBlockersForCombat(combat);
        });
        ops.put("ai: choose attackers", () -> {
            Combat combat = new Combat(active);
            game.getPhaseHandler().setCombat(combat);
            new AiAttackController(active).declareAttackers(combat);
        });

        List<Row> out = new ArrayList<>();
        for (Map.Entry<String, Op> e : ops.entrySet()) {
            if (only != null && Arrays.stream(only.split(",")).noneMatch(o -> e.getKey().contains(o))) {
                continue;
            }
            if (tooSlow.contains(e.getKey())) {
                System.out.printf(Locale.ROOT, "%5d permanents  %-52s skipped: over %.0f s per run on a smaller board%n", perms, e.getKey(), MAX_SECONDS_PER_RUN);
                continue;
            }
            Row r = new Row();
            r.permanents = perms;
            r.op = e.getKey();
            time(e.getValue(), secondsPerOp, r);
            out.add(r);
            if (r.microsPerOp > MAX_SECONDS_PER_RUN * 1e6) {
                tooSlow.add(e.getKey());
            }
            System.out.printf(Locale.ROOT, "%5d permanents  %-52s %12.1f us  (%d runs)%n", perms, r.op, r.microsPerOp, r.reps);
        }
        return out;
    }

    /** Puts a new copy of the card onto the owner's battlefield, without summoning sickness (also used by the tests). */
    static Card place(Game game, Player owner, String name) {
        IPaperCard pc = name.startsWith("token:") ? StaticData.instance().getAllTokens().getToken(name.substring(6))
                : StaticData.instance().getCommonCards().getCard(name);
        if (pc == null) {
            throw new IllegalArgumentException("card not found: " + name);
        }
        Card c = pc instanceof PaperCard paper ? Card.fromPaperCard(paper, owner) : CardFactory.getCard(pc, owner, game);
        Card placed = game.getAction().moveTo(ZoneType.Battlefield, c, null, null);
        placed.setSickness(false);
        return placed;
    }

    /**
     * Median time of one run, over as many runs as fit in the budget after one warm-up run: at least 5, or 1 when the
     * warm-up run alone took longer than the budget.
     */
    private static void time(Op op, double seconds, Row r) {
        long w0 = System.nanoTime();
        op.run();
        int min = System.nanoTime() - w0 > seconds * 1e9 ? 1 : 5;
        List<Long> ns = new ArrayList<>();
        long end = System.nanoTime() + (long) (seconds * 1e9);
        while (ns.size() < min || (System.nanoTime() < end && ns.size() < 100_000)) {
            long t0 = System.nanoTime();
            op.run();
            ns.add(System.nanoTime() - t0);
        }
        Collections.sort(ns);
        r.reps = ns.size();
        r.microsPerOp = ns.get(ns.size() / 2) / 1000.0;
    }

    /** Least-squares slope of log(time) against log(permanents), over boards of at least minPermanents. */
    static double exponent(List<Row> rows, String op, int minPermanents) {
        double sx = 0, sy = 0, sxx = 0, sxy = 0;
        int k = 0;
        for (Row r : rows) {
            if (!r.op.equals(op) || r.permanents < minPermanents || r.microsPerOp <= 0) {
                continue;
            }
            double x = Math.log(r.permanents);
            double y = Math.log(r.microsPerOp);
            sx += x;
            sy += y;
            sxx += x * x;
            sxy += x * y;
            k++;
        }
        if (k < 2) {
            return Double.NaN;
        }
        return (k * sxy - sx * sy) / (k * sxx - sx * sx);
    }

    public static String report(List<Row> rows) {
        return report(rows, "bears");
    }

    public static String report(List<Row> rows, String board) {
        Map<String, Map<Integer, Double>> byOp = new LinkedHashMap<>();
        TreeSet<Integer> sizes = new TreeSet<>();
        for (Row r : rows) {
            byOp.computeIfAbsent(r.op, k -> new TreeMap<>()).put(r.permanents, r.microsPerOp);
            sizes.add(r.permanents);
        }
        StringBuilder b = new StringBuilder("Microseconds per operation by permanents on the battlefield");
        b.append(" (" + RELEVANT.length + " rules-relevant cards, the rest " + board + " creatures and basic lands)\n");
        b.append(String.format(Locale.ROOT, "%-52s", "operation"));
        for (int s : sizes) {
            b.append(String.format(Locale.ROOT, " %10d", s));
        }
        b.append("   growth k (time ~ N^k, N >= 100)\n");
        for (Map.Entry<String, Map<Integer, Double>> e : byOp.entrySet()) {
            b.append(String.format(Locale.ROOT, "%-52s", e.getKey()));
            for (int s : sizes) {
                Double v = e.getValue().get(s);
                b.append(v == null ? String.format(Locale.ROOT, " %10s", "-") : String.format(Locale.ROOT, " %10.1f", v));
            }
            b.append(String.format(Locale.ROOT, "   %.2f%n", exponent(rows, e.getKey(), 100)));
        }
        return b.toString();
    }
}
