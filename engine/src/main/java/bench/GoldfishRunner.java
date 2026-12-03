package bench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.zip.GZIPOutputStream;

import forge.deck.Deck;

/**
 * Capacity goldfish: for each seed, the same opening (hand + library order) is played once per objective and plan
 * variant; the best value found at each checkpoint is kept per objective.
 */
public final class GoldfishRunner {

    public static final class Progress {
        public int done;
        public int total;
        public String current = "";
    }

    public static final class Cell {
        /** Plan variant (switch turn) that produced the best value at this checkpoint. */
        public int switchTurn;
        public Map<String, Double> metrics;
    }

    public static final class VariantInfo {
        public int switchTurn;
        public String end;
        public int endedAtPilotTurn;
        public boolean loopDemonstrated;
        public String loopCard;
        public int loopTurn;
        public boolean activationCapHit;
        public String capCard;
        public int steeredPlays;
        public long millis;
        public String log;
        public List<String> notes;
        public Map<Integer, Map<String, Double>> checkpoints;
    }

    public static final class ObjectiveTrial {
        public Map<Integer, Cell> best = new TreeMap<>();
        public List<VariantInfo> variants = new ArrayList<>();
    }

    public static final class Trial {
        public long seed;
        public List<String> openingHand;
        public String openingFingerprint;
        public boolean openingConsistent = true;
        public Map<String, ObjectiveTrial> objectives = new LinkedHashMap<>();
    }

    public static final class DeckInfo {
        public String name;
        public List<String> commanders;
        public int cards;
        public String hash;
        public List<DeckImport.Issue> unsupported;
        public boolean unsupportedRemoved;
        public List<String> aiLimited;
        public List<String> warnings;
        public List<DeckImport.Issue> ignoredLines;
        public List<String> main;
    }

    public static final class RunResult {
        public String id;
        public String kind = "goldfish";
        public String label;
        public String created;
        public String status = "queued";
        public String error;
        public Progress progress = new Progress();
        public long elapsedMs;
        public Map<String, Object> engine = new LinkedHashMap<>();
        public DeckInfo deck;
        public GoldfishConfig config;
        public String alignedTo;
        public List<String> assumptions = new ArrayList<>();
        public List<Metrics.Def> metrics = Metrics.ALL;
        public List<Trial> trials = new ArrayList<>();
        /** objective -> metric -> checkpoint -> stats over trials (best found per trial). */
        public Map<String, Map<String, Map<Integer, Stats>>> summary = new LinkedHashMap<>();
        /** Same, for the increment since the previous checkpoint (cumulative metrics only). */
        public Map<String, Map<String, Map<Integer, Stats>>> perInterval = new LinkedHashMap<>();
        public Map<String, Map<String, Integer>> flags = new LinkedHashMap<>();
    }

    private GoldfishRunner() { }

    public static List<String> assumptions(GoldfishConfig cfg) {
        List<String> a = new ArrayList<>();
        a.add("Rules engine: Forge (GPL-3.0). Every card, trigger and rules interaction is resolved by Forge; this tool only seats the players, steers the pilot and counts.");
        a.add("Capacity goldfish, not a win-rate prediction: " + cfg.opponents + " passive opponents never play lands or spells, never activate abilities, never attack or block, never pay optional costs and decline every optional action.");
        a.add("Opponents cannot lose the game (a fixture effect in their command zone), so damage keeps counting past 40 life and commander damage.");
        a.add("Choices the rules force on an opponent (which card to discard or sacrifice to your effect) are made by Forge's AI.");
        a.add("Opponent decks are a vanilla commander plus 99 Plains; they draw normally, so they hold cards your discard effects can hit. Their own cleanup discards are not counted.");
        a.add("Interaction run only: each opponent controls " + cfg.dummies.creatures + " inert " + cfg.dummies.power + "/" + cfg.dummies.toughness
                + " creature tokens, " + cfg.dummies.artifacts + " inert artifact(s) and " + cfg.dummies.enchantments + " inert enchantment(s)"
                + (cfg.dummies.refill ? ", topped back up at the start of each of your turns" : "")
                + ", so removal has legal targets. Other runs have empty opposing boards. These fixtures never act.");
        a.add("Checkpoint N = after the pilot's N-th turn (cleanup done, 'until end of turn' effects gone), including anything done during opponents' turns before it. The pilot always goes first.");
        a.add("Same opening per seed: the library is put in a seeded order before hands are drawn; every objective run and plan variant of a seed starts from that same hand and library (checked: see 'opening consistent'). "
                + ("keep7".equals(cfg.mulligan) ? "The pilot always keeps seven." : "Mulligans use Forge's AI decision, made before any objective-specific choice."));
        a.add("Best found, not optimal: for each objective the pilot plays Forge's AI plan until turn k, then steers toward the objective; k in " + cfg.switchTurns
                + ". At each checkpoint the best value over these variants is reported, so different checkpoints can come from different variants.");
        a.add("Steering: plays are rated from their Forge scripts, the top " + cfg.verifyCandidates
                + " are verified by playing them in a copy of the game, and the best verified gain is played; otherwise Forge's AI decides.");
        a.add("Attacks: the pilot attacks the first opponent in turn order with every creature able, except mana creatures (unless steering for damage) and creatures whose tap ability serves the objective at least as well as attacking (e.g. pingers).");
        a.add("Each run credits a capability only for that run's objective. A deathtouch pinger can add player damage in the damage run and creature removal in the interaction run; one activation is never counted for both.");
        a.add("Unbounded loops: if the same position recurs within a turn with more output each time (3+ iterations), the loop is flagged 'unbounded' and stopped at " + cfg.loopCap
                + " plays per turn; the counted value is the capped, finite part. Repeatable once-per-turn output (a pinger) is finite.");
        a.add("Usable mana counts the best repeatable mana ability of each permanent the pilot controls (lands, rocks, creatures). Abilities that cost mana to activate (filters, Cabal Coffers) and rituals in hand are not counted. Restricted mana, cost reducers and one-shot mana are listed separately.");
        a.add("'Extra cards drawn' = all draws minus one per draw step. Tutors, cards cast from exile/library/graveyard and regrowth are listed separately as other card access.");
        a.add("Cards Forge marks as hard for its AI are listed on the deck: Forge supports their rules, but the pilot may play them poorly.");
        if (cfg.fixedLibraryOrder) {
            a.add("TEST FIXTURE: library order is the list order (no shuffle).");
        }
        if (!cfg.startingBattlefield.isEmpty()) {
            a.add("TEST FIXTURE: pilot starts with " + cfg.startingBattlefield + " on the battlefield.");
        }
        return a;
    }

    /** Library order for one seed: deck cards aligned to a reference list (if any), then a seeded shuffle. */
    public static List<String> libraryOrder(List<String> main, List<String> alignTo, long seed, boolean fixed) {
        if (fixed) {
            return new ArrayList<>(main);
        }
        List<String> base = align(main, alignTo);
        Random r = new Random(seed * 0x9E3779B97F4A7C15L + 0x5DEECE66DL);
        for (int i = base.size() - 1; i > 0; i--) {
            int j = r.nextInt(i + 1);
            Collections.swap(base, i, j);
        }
        return base;
    }

    /**
     * Puts the cards of {@code deck} in the positions of the sorted reference list: shared cards take the same index,
     * new cards take the freed indices (sorted), extras are appended. With equal sizes the same seed then puts every
     * shared card at the same library position in both revisions.
     */
    static List<String> align(List<String> deck, List<String> reference) {
        List<String> mine = new ArrayList<>(deck);
        Collections.sort(mine);
        if (reference == null || reference.isEmpty()) {
            return mine;
        }
        List<String> ref = new ArrayList<>(reference);
        Collections.sort(ref);
        Map<String, Integer> left = new HashMap<>();
        for (String c : mine) {
            left.merge(c, 1, Integer::sum);
        }
        String[] slots = new String[Math.max(ref.size(), mine.size())];
        for (int i = 0; i < ref.size(); i++) {
            String c = ref.get(i);
            Integer n = left.get(c);
            if (n != null && n > 0) {
                slots[i] = c;
                left.put(c, n - 1);
            }
        }
        List<String> rest = new ArrayList<>();
        for (String c : mine) {
            if (left.getOrDefault(c, 0) > 0) {
                rest.add(c);
                left.merge(c, -1, Integer::sum);
            }
        }
        Iterator<String> it = rest.iterator();
        List<String> out = new ArrayList<>();
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] == null && it.hasNext()) {
                slots[i] = it.next();
            }
            if (slots[i] != null) {
                out.add(slots[i]);
            }
        }
        while (it.hasNext()) {
            out.add(it.next());
        }
        return out;
    }

    public static RunResult run(DeckImport.Result deck, GoldfishConfig cfg, List<String> alignTo, Path runDir,
                                RunResult r, Consumer<RunResult> onProgress) throws IOException {
        cfg.validate();
        long t0 = System.currentTimeMillis();
        r.status = "running";
        r.config = cfg;
        r.assumptions = assumptions(cfg);
        r.engine.put("name", "Forge");
        r.engine.put("version", ForgeRuntime.forgeVersion());
        r.engine.put("commit", System.getProperty("bench.forgeCommit", "unknown"));
        r.engine.put("cards", ForgeRuntime.cardCount());
        r.engine.put("where", "Local JVM (Java " + System.getProperty("java.version") + ") on " + System.getProperty("os.name"));
        r.deck = deckInfo(deck, cfg);
        if (!deck.unsupported.isEmpty() && "block".equals(cfg.unsupportedPolicy)) {
            r.status = "blocked";
            r.error = deck.unsupported.size() + " card(s) are not supported by Forge. Fix the names, or re-run with unsupported cards removed (they will be listed on the result).";
            return r;
        }
        if (deck.commanders.isEmpty()) {
            r.status = "blocked";
            r.error = "No commander found in the list.";
            return r;
        }
        if (deck.unsupported.size() > 0) {
            r.assumptions.add(0, "INCOMPLETE DECK: " + deck.unsupported.size() + " unsupported card(s) were removed and the deck was simulated with "
                    + deck.cardCount() + " cards: " + deck.unsupported.stream().map(DeckImport.Issue::text).toList());
        }
        Deck forgeDeck = DeckImport.toForgeDeck(deck);
        Path logs = runDir.resolve("logs");
        Files.createDirectories(logs);

        List<Objective> objectives = cfg.objectives.stream().map(Objective::parse).toList();
        r.progress.total = cfg.trials * objectives.size() * cfg.switchTurns.size();
        r.trials = new ArrayList<>();
        for (int i = 0; i < cfg.trials; i++) {
            Trial t = new Trial();
            t.seed = cfg.baseSeed + i;
            for (Objective o : objectives) {
                t.objectives.put(o.key(), new ObjectiveTrial());
            }
            r.trials.add(t);
        }

        ExecutorService pool = Executors.newFixedThreadPool(cfg.threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (Trial t : r.trials) {
                List<String> order = libraryOrder(deck.main, alignTo, t.seed, cfg.fixedLibraryOrder);
                for (Objective o : objectives) {
                    for (int k : cfg.switchTurns) {
                        futures.add(pool.submit(() -> {
                            if (Cancel.requested(cfg.cancel)) {
                                return null;
                            }
                            GameRun.Result g = GameRun.goldfish(forgeDeck, cfg, o, k, t.seed, order);
                            if ("cancelled".equals(g.end)) {
                                return null;
                            }
                            String logName = null;
                            if (cfg.keepLogs) {
                                logName = t.seed + "-" + o.key() + "-k" + k + ".txt.gz";
                                writeLog(logs.resolve(logName), g.log);
                            }
                            synchronized (r) {
                                VariantInfo v = new VariantInfo();
                                v.switchTurn = k;
                                v.end = g.end;
                                v.endedAtPilotTurn = g.endedAtPilotTurn;
                                v.loopDemonstrated = g.loopDemonstrated;
                                v.loopCard = g.loopCard;
                                v.loopTurn = g.loopTurn;
                                v.activationCapHit = g.activationCapHit;
                                v.capCard = g.capCard;
                                v.steeredPlays = g.steeredPlays;
                                v.millis = g.millis;
                                v.log = logName;
                                v.notes = g.notes;
                                v.checkpoints = g.checkpoints;
                                ObjectiveTrial ot = t.objectives.get(o.key());
                                ot.variants.add(v);
                                if (t.openingHand == null) {
                                    t.openingHand = g.openingHand;
                                    t.openingFingerprint = g.openingFingerprint;
                                } else if (!Objects.equals(t.openingFingerprint, g.openingFingerprint)) {
                                    t.openingConsistent = false;
                                }
                                r.progress.done++;
                                r.progress.current = "seed " + t.seed + " " + o.key() + " (switch turn " + k + "): " + g.end;
                                r.elapsedMs = System.currentTimeMillis() - t0;
                            }
                            if (onProgress != null) {
                                onProgress.accept(r);
                            }
                            return null;
                        }));
                    }
                }
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (ExecutionException e) {
                    throw new IOException("game failed: " + e.getCause(), e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted");
                }
            }
        } finally {
            pool.shutdownNow();
        }
        boolean cancelled = Cancel.requested(cfg.cancel);
        if (cancelled) {
            // keep only seeds whose every objective run finished, so the summary compares like with like
            r.trials.removeIf(t -> t.objectives.values().stream().anyMatch(ot -> ot.variants.size() < cfg.switchTurns.size()));
            r.assumptions.add(0, "Stopped early: " + r.trials.size() + " of " + cfg.trials + " seeds finished; results cover those seeds only.");
        }
        for (Trial t : r.trials) {
            for (Map.Entry<String, ObjectiveTrial> e : t.objectives.entrySet()) {
                e.getValue().variants.sort(Comparator.comparingInt(v -> v.switchTurn));
                pickBest(Objective.parse(e.getKey()), e.getValue(), cfg.checkpoints);
            }
        }
        summarize(r, objectives, cfg.checkpoints);
        r.elapsedMs = System.currentTimeMillis() - t0;
        r.status = cancelled ? "cancelled" : "done";
        return r;
    }

    static DeckInfo deckInfo(DeckImport.Result deck, GoldfishConfig cfg) {
        DeckInfo d = new DeckInfo();
        d.name = deck.name;
        d.commanders = deck.commanders;
        d.cards = deck.cardCount();
        d.hash = deck.hash;
        d.unsupported = deck.unsupported;
        d.unsupportedRemoved = !deck.unsupported.isEmpty() && "remove".equals(cfg.unsupportedPolicy);
        d.aiLimited = deck.aiLimited;
        d.warnings = deck.warnings;
        d.ignoredLines = deck.ignoredLines;
        d.main = deck.main;
        return d;
    }

    /** Best found per checkpoint: the variant with the highest primary metric (ties: earliest switch turn). */
    static void pickBest(Objective o, ObjectiveTrial ot, List<Integer> checkpoints) {
        ot.best.clear();
        for (int cp : checkpoints) {
            Cell best = null;
            double bestVal = Double.NEGATIVE_INFINITY;
            for (VariantInfo v : ot.variants) {
                Map<String, Double> m = v.checkpoints.get(cp);
                if (m == null) {
                    continue;
                }
                double val = m.getOrDefault(o.primaryMetric, 0.0);
                if (val > bestVal) {
                    bestVal = val;
                    best = new Cell();
                    best.switchTurn = v.switchTurn;
                    best.metrics = m;
                }
            }
            if (best != null) {
                ot.best.put(cp, best);
            }
        }
    }

    static void summarize(RunResult r, List<Objective> objectives, List<Integer> checkpoints) {
        r.summary.clear();
        r.perInterval.clear();
        r.flags.clear();
        for (Objective o : objectives) {
            Map<String, Map<Integer, Stats>> byMetric = new LinkedHashMap<>();
            Map<String, Map<Integer, Stats>> byInterval = new LinkedHashMap<>();
            for (Metrics.Def d : Metrics.forObjective(o.key())) {
                Map<Integer, Stats> perCp = new TreeMap<>();
                Map<Integer, Stats> perIv = new TreeMap<>();
                Integer prev = null;
                for (int cp : checkpoints) {
                    List<Double> vals = new ArrayList<>();
                    List<Double> inc = new ArrayList<>();
                    for (Trial t : r.trials) {
                        Cell c = t.objectives.get(o.key()).best.get(cp);
                        if (c == null) {
                            continue;
                        }
                        double v = c.metrics.getOrDefault(d.key(), 0.0);
                        vals.add(v);
                        double before = 0;
                        if (prev != null) {
                            Cell pc = t.objectives.get(o.key()).best.get(prev);
                            before = pc == null ? 0 : pc.metrics.getOrDefault(d.key(), 0.0);
                        }
                        inc.add(v - before);
                    }
                    perCp.put(cp, Stats.of(vals));
                    if (d.cumulative()) {
                        perIv.put(cp, Stats.of(inc));
                    }
                    prev = cp;
                }
                byMetric.put(d.key(), perCp);
                if (d.cumulative()) {
                    byInterval.put(d.key(), perIv);
                }
            }
            r.summary.put(o.key(), byMetric);
            r.perInterval.put(o.key(), byInterval);
            Map<String, Integer> f = new LinkedHashMap<>();
            int loops = 0;
            int caps = 0;
            int early = 0;
            int inconsistent = 0;
            for (Trial t : r.trials) {
                ObjectiveTrial ot = t.objectives.get(o.key());
                if (ot.variants.stream().anyMatch(v -> v.loopDemonstrated)) {
                    loops++;
                }
                if (ot.variants.stream().anyMatch(v -> v.activationCapHit)) {
                    caps++;
                }
                if (ot.variants.stream().anyMatch(v -> !"completed".equals(v.end))) {
                    early++;
                }
                if (!t.openingConsistent) {
                    inconsistent++;
                }
            }
            f.put("trialsWithUnboundedLoop", loops);
            f.put("trialsWithActivationCap", caps);
            f.put("trialsEndedEarly", early);
            f.put("trialsWithInconsistentOpening", inconsistent);
            r.flags.put(o.key(), f);
        }
    }

    static void writeLog(Path p, List<String> lines) throws IOException {
        try (Writer w = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(p)), StandardCharsets.UTF_8)) {
            for (String l : lines) {
                w.write(l);
                w.write('\n');
            }
        }
    }
}
