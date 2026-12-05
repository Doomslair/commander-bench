package bench;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

import com.google.common.eventbus.Subscribe;

import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.deck.io.DeckSerializer;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.event.GameEvent;
import forge.game.event.GameEventTurnBegan;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;

/**
 * Four-player Commander tournament between decks, every seat piloted by Forge's AI.
 * <ol>
 *   <li><b>Qualification:</b> every unordered combination of four decks plays one pod game (exhaustive round robin),
 *       or, when that is too many games, a balanced sample: every deck plays the same number of pods, pairs of decks
 *       meet as evenly as the greedy design allows, and seats are balanced per deck. 3/2/1/0 points for 1st-4th.</li>
 *   <li><b>Ranking:</b> qualification points, then average placement, then win rate, then a seeded lottery.</li>
 *   <li><b>Semifinals:</b> the top 16 in pods A (1, 8, 9, 16), B (2, 7, 10, 15), C (3, 6, 11, 14), D (4, 5, 12, 13).
 *       Each pod plays {@code playoffGames} games with rotating seats; the pod's winner advances.</li>
 *   <li><b>Grand final:</b> the four pod winners, scored the same way.</li>
 * </ol>
 * Every game has a recorded seed and replays identically; nothing here is estimated or invented.
 */
public final class TournamentRunner {
    private TournamentRunner() { }

    /** Points for 1st, 2nd, 3rd and 4th place (fixed by the tournament rules). */
    static final double[] POINTS = {3, 2, 1, 0};
    static final int[][] SEMIFINAL_SEEDS = {{1, 8, 9, 16}, {2, 7, 10, 15}, {3, 6, 11, 14}, {4, 5, 12, 13}};
    public static final String[] POD_NAMES = {"A", "B", "C", "D"};

    public static final class Entrant {
        public int id;
        public String name;
        public String kind;
        public List<String> commanders = new ArrayList<>();
        public int cards;
        public List<String> aiLimited = new ArrayList<>();
        transient Deck deck;
    }

    public static final class GameRecord {
        /** "qualification", "semifinal", "final". */
        public String stage;
        /** Qualification pod number, or semifinal pod index (0-3 = A-D), or 0 for the final. */
        public int pod;
        public int game;
        public long seed;
        /** Entrant ids in seat order; seat 1 takes the first turn. */
        public List<Integer> seats = new ArrayList<>();
        /** "win", "draw", "turn limit", "board limit", "action limit", "timeout", "error". */
        public String end;
        public Integer winner;
        /** Per seat: points (3/2/1/0, ties share) and placement (1-4, ties share). Null for an error (void game). */
        public double[] points;
        public double[] placement;
        /** Per seat: the game turn the seat was eliminated, or 0 if it was not. */
        public int[] eliminatedOnTurn;
        public int gameTurns;
        public long millis;
        public String log;
        public String note;
        /**
         * Per seat: whether Monte Carlo was switched on for that player, as its AI controller read it in the game (not
         * as configured). Recorded only when some entrant has Monte Carlo on; null otherwise and in older files.
         */
        public boolean[] monteCarlo;
        /** Per seat name: AI decisions timed and their summed milliseconds (not written to the tournament's JSON). */
        public transient java.util.Map<String, double[]> playerDecisions;
        /** Nanoseconds of each AI decision by kind (not written to the tournament's JSON). */
        public transient java.util.Map<String, List<Long>> decisionNanos;
    }

    public static final class Standing {
        public int id;
        public String name;
        public double points;
        public int games;
        public int voidGames;
        public double avgPlacement;
        public double wins;
        public double winRate;
        /** Share of games finishing 1st, 2nd, 3rd, 4th (tied places split evenly). */
        public double[] placements = new double[4];
        public int seatGames[] = new int[4];
        public int qualificationRank;
        public int finalRank;
        /** "champion", "final", "semifinal", "qualification". */
        public String eliminatedIn;
        transient double lottery;
    }

    public static final class Playoff {
        public String name;
        public List<Integer> entrants = new ArrayList<>();
        public List<Integer> qualificationRanks = new ArrayList<>();
        public List<GameRecord> games = new ArrayList<>();
        /** Entrant id -> {points, wins, placement sum, scored games}. */
        public Map<Integer, double[]> totals = new LinkedHashMap<>();
        /** Entrant ids, best first. */
        public List<Integer> order = new ArrayList<>();
        public Integer winner;
        public String decidedBy;
    }

    public static final class Design {
        public int decks;
        public long combinations;
        public boolean exhaustive;
        public int pods;
        public int podsPerDeckMin;
        public int podsPerDeckMax;
        public int pairMeetingsMin;
        public int pairMeetingsMax;
        public double pairMeetingsMean;
        public int seatGamesMin;
        public int seatGamesMax;
        public int distinctPods;
        public String method;
    }

    public static final class TournamentResult {
        public String id;
        public String kind = "tournament";
        public String label;
        public String created;
        public String status = "queued";
        public String error;
        public GoldfishRunner.Progress progress = new GoldfishRunner.Progress();
        public long elapsedMs;
        public Map<String, Object> engine = new LinkedHashMap<>();
        public TournamentConfig config;
        public List<Entrant> entrants = new ArrayList<>();
        public Design design;
        public List<GameRecord> qualification = new ArrayList<>();
        public List<Standing> standings = new ArrayList<>();
        public List<Playoff> semifinals = new ArrayList<>();
        public Playoff grandFinal;
        public Integer champion;
        public int totalGames;
        public Map<String, Integer> gamesByEnd = new TreeMap<>();
        public List<String> method = new ArrayList<>();
        public List<String> limitations = new ArrayList<>();
        /** Games being played right now, for the live viewer (not saved). */
        public transient Map<String, GameWatch> live = new java.util.concurrent.ConcurrentHashMap<>();
    }

    // ---------------------------------------------------------------- entrants

    static List<Entrant> loadEntrants(TournamentConfig cfg) {
        List<Entrant> out = new ArrayList<>();
        Map<String, File> precons = new HashMap<>();
        for (File f : PodRunner.pool(null)) {
            precons.put(f.getName().replace(".dck", ""), f);
        }
        for (TournamentConfig.Entry e : cfg.entrants) {
            Entrant x = new Entrant();
            x.id = out.size();
            x.name = e.name;
            x.kind = e.kind;
            if ("precon".equals(e.kind)) {
                File f = precons.get(e.precon);
                if (f == null) {
                    throw new IllegalArgumentException("Unknown precon: " + e.precon);
                }
                x.deck = DeckSerializer.fromFile(f);
                for (var c : x.deck.get(DeckSection.Commander).toFlatList()) {
                    x.commanders.add(c.getName());
                }
                x.cards = x.deck.getMain().countAll() + x.deck.get(DeckSection.Commander).countAll();
                for (var c : x.deck.getMain().toFlatList()) {
                    if (c.getRules().getAiHints().getRemAIDecks() && !x.aiLimited.contains(c.getName())) {
                        x.aiLimited.add(c.getName());
                    }
                }
            } else {
                DeckImport.Result r = DeckImport.parse(e.list == null ? "" : e.list);
                if (!r.unsupported.isEmpty()) {
                    throw new IllegalArgumentException(e.name + ": " + r.unsupported.size() + " card(s) are not in Forge, e.g. line "
                            + r.unsupported.get(0).lineNo() + " '" + r.unsupported.get(0).text() + "'.");
                }
                if (r.commanders.isEmpty()) {
                    throw new IllegalArgumentException(e.name + ": no commander found.");
                }
                x.deck = DeckImport.toForgeDeck(r);
                x.commanders.addAll(r.commanders);
                x.cards = r.cardCount();
                x.aiLimited.addAll(r.aiLimited);
            }
            out.add(x);
        }
        if (cfg.aiDeckKnowledge) {
            final List<Deck> decks = new ArrayList<>();
            out.forEach(x -> decks.add(x.deck));
            DeckKnowledge.prepare(decks);
        }
        return out;
    }

    // ---------------------------------------------------------------- qualification design

    static long choose4(long n) {
        return n < 4 ? 0 : n * (n - 1) * (n - 2) * (n - 3) / 24;
    }

    /** Qualification pods (entrant ids in seat order), deterministic for the seed. */
    public static List<int[]> schedule(int n, int maxPods, long seed, Design d) {
        Random rng = new Random(seed * 0x9E3779B97F4A7C15L + 17);
        long combos = choose4(n);
        List<int[]> pods = new ArrayList<>();
        d.decks = n;
        d.combinations = combos;
        if (combos <= maxPods) {
            d.exhaustive = true;
            for (int a = 0; a < n; a++) {
                for (int b = a + 1; b < n; b++) {
                    for (int c = b + 1; c < n; c++) {
                        for (int e = c + 1; e < n; e++) {
                            pods.add(new int[] {a, b, c, e});
                        }
                    }
                }
            }
            Collections.shuffle(pods, rng);
            d.method = "Exhaustive: all " + combos + " combinations of 4 of the " + n + " decks, one game each.";
        } else {
            int p = maxPods;
            while (p > 0 && (4L * p) % n != 0) {
                p--; // every deck plays exactly 4p/n pods
            }
            if (p == 0) {
                throw new IllegalArgumentException("Too few qualification pods for " + n + " decks.");
            }
            // several seeded greedy draws; keep the one with the fewest repeated pods, then the most even pair meetings
            long[] bestScore = null;
            for (int attempt = 0; attempt < RESTARTS; attempt++) {
                List<int[]> cand = greedy(n, p, new Random(rng.nextLong()));
                long[] score = drawScore(n, cand);
                if (bestScore == null || Arrays.compare(score, bestScore) < 0) {
                    bestScore = score;
                    pods = cand;
                }
            }
            d.method = "Balanced sample: C(" + n + ",4) = " + combos + " combinations is more than the limit of " + maxPods
                    + " pods, so " + p + " pods were drawn greedily (seeded, best of " + RESTARTS + " draws): each pod takes the decks that have played least, "
                    + "then avoids repeating a combination already drawn, then prefers decks that have met the chosen decks least, so every deck plays exactly " + (4 * p / n) + " pods.";
        }
        // seats: each pod's decks take the seat order that keeps every deck's seat counts most even
        int[][] seat = new int[n][4];
        List<int[]> perms = permutations();
        List<int[]> seated = new ArrayList<>();
        for (int[] pod : pods) {
            Collections.shuffle(perms, rng);
            int[] best = null;
            int bestCost = Integer.MAX_VALUE;
            for (int[] perm : perms) {
                int cost = 0;
                for (int i = 0; i < 4; i++) {
                    cost += seat[pod[perm[i]]][i];
                }
                if (cost < bestCost) {
                    bestCost = cost;
                    best = perm;
                }
            }
            int[] s = new int[4];
            for (int i = 0; i < 4; i++) {
                s[i] = pod[best[i]];
                seat[s[i]][i]++;
            }
            seated.add(s);
        }
        // design statistics
        int[] appear = new int[n];
        int[][] pair = new int[n][n];
        Set<String> distinct = new HashSet<>();
        for (int[] s : seated) {
            int[] sorted = s.clone();
            Arrays.sort(sorted);
            distinct.add(Arrays.toString(sorted));
            for (int i = 0; i < 4; i++) {
                appear[s[i]]++;
                for (int j = i + 1; j < 4; j++) {
                    pair[Math.min(s[i], s[j])][Math.max(s[i], s[j])]++;
                }
            }
        }
        d.pods = seated.size();
        d.distinctPods = distinct.size();
        d.podsPerDeckMin = Arrays.stream(appear).min().orElse(0);
        d.podsPerDeckMax = Arrays.stream(appear).max().orElse(0);
        int pmin = Integer.MAX_VALUE;
        int pmax = 0;
        long psum = 0;
        int pairs = 0;
        int smin = Integer.MAX_VALUE;
        int smax = 0;
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                pmin = Math.min(pmin, pair[i][j]);
                pmax = Math.max(pmax, pair[i][j]);
                psum += pair[i][j];
                pairs++;
            }
            for (int k = 0; k < 4; k++) {
                smin = Math.min(smin, seat[i][k]);
                smax = Math.max(smax, seat[i][k]);
            }
        }
        d.pairMeetingsMin = pmin;
        d.pairMeetingsMax = pmax;
        d.pairMeetingsMean = pairs == 0 ? 0 : (double) psum / pairs;
        d.seatGamesMin = smin;
        d.seatGamesMax = smax;
        return seated;
    }

    static final int RESTARTS = 16;

    /** One greedy balanced draw of p pods. */
    private static List<int[]> greedy(int n, int p, Random rng) {
        List<int[]> pods = new ArrayList<>();
        int[] appear = new int[n];
        int[][] pair = new int[n][n];
        Set<String> used = new HashSet<>();
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            order.add(i);
        }
        for (int k = 0; k < p; k++) {
            int[] pod = new int[4];
            for (int slot = 0; slot < 4; slot++) {
                Collections.shuffle(order, rng);
                int best = -1;
                long bestKey = Long.MAX_VALUE;
                for (int x : order) {
                    boolean taken = false;
                    long pairs = 0;
                    for (int j = 0; j < slot; j++) {
                        taken |= pod[j] == x;
                        pairs += (long) pair[x][pod[j]] * pair[x][pod[j]]; // squares: spread meetings evenly
                    }
                    if (taken) {
                        continue;
                    }
                    // the last deck of a pod avoids completing a combination already played (cover new pods first)
                    boolean repeat = false;
                    if (slot == 3) {
                        int[] c = {pod[0], pod[1], pod[2], x};
                        Arrays.sort(c);
                        repeat = used.contains(Arrays.toString(c));
                    }
                    long key = appear[x] * 1_000_000_000_000L + (repeat ? 1_000_000_000L : 0) + pairs;
                    if (key < bestKey) {
                        bestKey = key;
                        best = x;
                    }
                }
                pod[slot] = best;
            }
            int[] sorted = pod.clone();
            Arrays.sort(sorted);
            used.add(Arrays.toString(sorted));
            for (int i = 0; i < 4; i++) {
                appear[pod[i]]++;
                for (int j = 0; j < 4; j++) {
                    if (i != j) {
                        pair[pod[i]][pod[j]]++;
                    }
                }
            }
            pods.add(sorted);
        }
        return pods;
    }

    /** {repeated pods, pair-meeting range, sum of squared pair meetings}: lower is more balanced. */
    private static long[] drawScore(int n, List<int[]> pods) {
        Set<String> distinct = new HashSet<>();
        int[][] pair = new int[n][n];
        for (int[] q : pods) {
            distinct.add(Arrays.toString(q));
            for (int i = 0; i < 4; i++) {
                for (int j = i + 1; j < 4; j++) {
                    pair[Math.min(q[i], q[j])][Math.max(q[i], q[j])]++;
                }
            }
        }
        int min = Integer.MAX_VALUE;
        int max = 0;
        long sq = 0;
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                min = Math.min(min, pair[i][j]);
                max = Math.max(max, pair[i][j]);
                sq += (long) pair[i][j] * pair[i][j];
            }
        }
        return new long[] {pods.size() - distinct.size(), max - min, sq};
    }

    private static List<int[]> permutations() {
        List<int[]> l = new ArrayList<>();
        for (int a = 0; a < 4; a++) {
            for (int b = 0; b < 4; b++) {
                for (int c = 0; c < 4; c++) {
                    int e = 6 - a - b - c;
                    if (a != b && a != c && b != c && e != a && e != b && e != c && e >= 0 && e < 4) {
                        l.add(new int[] {a, b, c, e});
                    }
                }
            }
        }
        return l;
    }

    // ---------------------------------------------------------------- seeds

    static long qualificationSeed(long base, int pod) {
        return base + pod;
    }

    static long semifinalSeed(long base, int pod, int game) {
        return base + 10_000_000L + pod * 1000L + game;
    }

    static long finalSeed(long base, int game) {
        return base + 20_000_000L + game;
    }

    // ---------------------------------------------------------------- run

    public static TournamentResult run(TournamentConfig cfg, Path runDir, TournamentResult r, TournamentResult resumeFrom,
                                       Consumer<TournamentResult> onProgress) throws IOException {
        cfg.validate();
        long t0 = System.currentTimeMillis();
        r.status = "running";
        r.config = cfg;
        cfg.aiInformationAccess = cfg.aiDeckKnowledge ? DeckKnowledge.source() : "none";
        r.engine.put("name", "Forge");
        r.engine.put("version", ForgeRuntime.forgeVersion());
        r.engine.put("commit", System.getProperty("bench.forgeCommit", "unknown"));
        r.engine.put("where", "Local JVM (Java " + System.getProperty("java.version") + ") on " + System.getProperty("os.name")
                + ", " + Runtime.getRuntime().availableProcessors() + " cores");
        List<Entrant> ents;
        try {
            ents = loadEntrants(cfg);
        } catch (IllegalArgumentException e) {
            r.status = "blocked";
            r.error = e.getMessage();
            return r;
        }
        r.entrants = ents;
        Path logs = runDir.resolve("logs");
        Files.createDirectories(logs);
        Map<String, GameRecord> previous = new HashMap<>();
        if (resumeFrom != null) {
            for (GameRecord g : allGames(resumeFrom)) {
                if (g.end != null && !"cancelled".equals(g.end)) {
                    previous.put(key(g), g);
                }
            }
        }

        // qualification
        r.design = new Design();
        List<int[]> pods = schedule(ents.size(), cfg.maxQualificationPods, cfg.baseSeed, r.design);
        r.progress.total = pods.size() + 4 * cfg.playoffGames + cfg.playoffGames;
        List<GameRecord> jobs = new ArrayList<>();
        for (int i = 0; i < pods.size(); i++) {
            jobs.add(job("qualification", i, 0, qualificationSeed(cfg.baseSeed, i), pods.get(i)));
        }
        r.qualification = jobs;
        if (!playAll(jobs, cfg, ents, logs, previous, r, t0, onProgress)) {
            return finishCancelled(r, cfg, t0);
        }
        r.standings = standings(ents, r.qualification, cfg.baseSeed);

        // semifinals
        for (int p = 0; p < 4; p++) {
            Playoff po = new Playoff();
            po.name = "Semifinal " + POD_NAMES[p];
            for (int seedRank : SEMIFINAL_SEEDS[p]) {
                po.entrants.add(r.standings.get(seedRank - 1).id);
                po.qualificationRanks.add(seedRank);
            }
            for (int g = 0; g < cfg.playoffGames; g++) {
                po.games.add(job("semifinal", p, g, semifinalSeed(cfg.baseSeed, p, g), rotate(po.entrants, g)));
            }
            r.semifinals.add(po);
        }
        List<GameRecord> semiGames = new ArrayList<>();
        r.semifinals.forEach(po -> semiGames.addAll(po.games));
        if (!playAll(semiGames, cfg, ents, logs, previous, r, t0, onProgress)) {
            return finishCancelled(r, cfg, t0);
        }
        Map<Integer, Integer> qualRank = new HashMap<>();
        for (Standing s : r.standings) {
            qualRank.put(s.id, s.qualificationRank);
        }
        for (Playoff po : r.semifinals) {
            decide(po, qualRank);
        }

        // grand final
        Playoff fin = new Playoff();
        fin.name = "Grand final";
        for (Playoff po : r.semifinals) {
            fin.entrants.add(po.winner);
            fin.qualificationRanks.add(qualRank.get(po.winner));
        }
        for (int g = 0; g < cfg.playoffGames; g++) {
            fin.games.add(job("final", 0, g, finalSeed(cfg.baseSeed, g), rotate(fin.entrants, g)));
        }
        r.grandFinal = fin;
        if (!playAll(fin.games, cfg, ents, logs, previous, r, t0, onProgress)) {
            return finishCancelled(r, cfg, t0);
        }
        decide(fin, qualRank);
        r.champion = fin.winner;
        finalRanks(r);
        summarizeRun(r, cfg);
        r.elapsedMs = System.currentTimeMillis() - t0;
        r.status = "done";
        return r;
    }

    private static TournamentResult finishCancelled(TournamentResult r, TournamentConfig cfg, long t0) {
        if (r.standings.isEmpty() && !r.qualification.isEmpty()) {
            r.standings = standings(r.entrants, r.qualification, cfg.baseSeed); // provisional
        }
        summarizeRun(r, cfg);
        r.limitations.add(0, "STOPPED EARLY: the tournament was not finished. Standings are provisional and cover only the games played. "
                + "Resume it to play the rest; finished games are kept.");
        r.elapsedMs = System.currentTimeMillis() - t0;
        r.status = "cancelled";
        return r;
    }

    public static List<GameRecord> allGames(TournamentResult r) {
        List<GameRecord> l = new ArrayList<>(r.qualification);
        for (Playoff p : r.semifinals) {
            l.addAll(p.games);
        }
        if (r.grandFinal != null) {
            l.addAll(r.grandFinal.games);
        }
        return l;
    }

    private static String key(GameRecord g) {
        return g.stage + "/" + g.pod + "/" + g.game + "/" + g.seed + "/" + g.seats;
    }

    private static GameRecord job(String stage, int pod, int game, long seed, int[] seats) {
        GameRecord g = new GameRecord();
        g.stage = stage;
        g.pod = pod;
        g.game = game;
        g.seed = seed;
        for (int s : seats) {
            g.seats.add(s);
        }
        return g;
    }

    private static GameRecord job(String stage, int pod, int game, long seed, List<Integer> seats) {
        return job(stage, pod, game, seed, seats.stream().mapToInt(Integer::intValue).toArray());
    }

    /** Seat order for playoff game g: the pod's decks rotated by g, so over 4 games every deck sits in every seat. */
    static List<Integer> rotate(List<Integer> l, int g) {
        List<Integer> out = new ArrayList<>(l);
        Collections.rotate(out, -(g % l.size()));
        return out;
    }

    /** Plays the jobs that have no result yet. False if cancelled. */
    private static boolean playAll(List<GameRecord> jobs, TournamentConfig cfg, List<Entrant> ents, Path logs,
                                   Map<String, GameRecord> previous, TournamentResult r, long t0,
                                   Consumer<TournamentResult> onProgress) throws IOException {
        ExecutorService exec = Executors.newFixedThreadPool(cfg.threads);
        try {
            List<GameRecord> todo = new ArrayList<>();
            List<GameRecord> played = new ArrayList<>();
            for (int i = 0; i < jobs.size(); i++) {
                GameRecord j = jobs.get(i);
                GameRecord prev = previous.get(key(j));
                if (prev != null) {
                    jobs.set(i, prev);
                    played.add(prev);
                    synchronized (r) {
                        r.progress.done++;
                    }
                    continue;
                }
                todo.add(j);
            }
            // each worker takes the game predicted to be longest next (see GameQueue); the order changes no result
            GameQueue queue = new GameQueue(todo);
            for (GameRecord g : played) {
                queue.finished(g);
            }
            List<Future<?>> fs = new ArrayList<>();
            for (int t = 0; t < Math.min(cfg.threads, todo.size()); t++) {
                fs.add(exec.submit(() -> {
                    for (GameRecord j; (j = queue.next()) != null; ) {
                        if (Cancel.requested(cfg.cancel)) {
                            return null;
                        }
                        try {
                            playJob(j, cfg, ents, logs, r, t0, onProgress);
                        } catch (IOException | RuntimeException e) {
                            queue.abandon(); // the other workers stop after their current game
                            throw e;
                        }
                        queue.finished(j);
                    }
                    return null;
                }));
            }
            for (Future<?> f : fs) {
                try {
                    f.get();
                } catch (ExecutionException e) {
                    throw new IOException("tournament game failed: " + e.getCause(), e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted");
                }
            }
        } finally {
            exec.shutdownNow();
        }
        return !Cancel.requested(cfg.cancel);
    }

    static String describe(GameRecord g, List<Entrant> ents) {
        String stage = g.stage.equals("qualification") ? "qualification pod " + (g.pod + 1)
                : g.stage.equals("semifinal") ? "semifinal " + POD_NAMES[g.pod] + " game " + (g.game + 1) : "final game " + (g.game + 1);
        return stage + ": " + (g.winner != null ? ents.get(g.winner).name + " won" : g.end);
    }

    /** "Qualification pod 12", "Semifinal B, game 3", "Grand final, game 2". */
    public static String title(GameRecord g) {
        return g.stage.equals("qualification") ? "Qualification pod " + (g.pod + 1)
                : g.stage.equals("semifinal") ? "Semifinal " + POD_NAMES[g.pod] + ", game " + (g.game + 1) : "Grand final, game " + (g.game + 1);
    }

    static List<String> seatNames(GameRecord g, List<Entrant> ents) {
        List<String> l = new ArrayList<>();
        for (int id : g.seats) {
            l.add(ents.get(id).name);
        }
        return l;
    }

    /**
     * Plays a recorded game again from its seed, for watching. Games are deterministic, so the replay should end exactly
     * as recorded; the caller compares the returned record with the original and says so if it differs.
     */
    public static GameRecord replay(TournamentResult r, GameRecord g, GameWatch watch, Cancel cancel) throws IOException {
        TournamentConfig cfg = Json.GSON.fromJson(Json.GSON.toJson(r.config), TournamentConfig.class);
        cfg.cancel = cancel;
        cfg.keepLogs = false;
        cfg.gameTimeoutSeconds = 0; // a paused replay must not time out
        List<Entrant> ents = loadEntrants(cfg);
        GameRecord n = job(g.stage, g.pod, g.game, g.seed, g.seats);
        play(n, cfg, ents, null, watch);
        return n;
    }

    public static GameWatch watchFor(TournamentResult r, GameRecord g) {
        return new GameWatch(title(g), seatNames(g, r.entrants), true);
    }

    /** How a game ends without a winner, with the limits of this configuration (the defaults give the original wording). */
    static String gameEndText(TournamentConfig cfg) {
        StringBuilder sb = new StringBuilder("Game end: ");
        java.util.List<String> limits = new ArrayList<>();
        if (cfg.maxPermanents > 0) {
            limits.add("a game whose battlefield passes " + cfg.maxPermanents + " permanents (runaway token loops would otherwise exhaust memory)");
        }
        if (cfg.maxActionsPerTurn > 0) {
            limits.add("one with more than " + cfg.maxActionsPerTurn + " spells, abilities and land plays in a single turn (a loop)");
        }
        if (cfg.maxRounds > 0) {
            sb.append("a game with no winner after ").append(cfg.maxRounds).append(" rounds (").append(cfg.maxRounds * 4)
                    .append(" game turns) stops at the turn limit and is scored as above (survivors by life).");
            if (!limits.isEmpty()) {
                sb.append(" So does ").append(String.join(" and ", limits)).append('.');
            }
        } else {
            sb.append("there is no turn limit.");
            if (!limits.isEmpty()) {
                sb.append(" A game stops, and is scored as above (survivors by life), at ").append(String.join(" and at ", limits)).append('.');
            }
        }
        if (cfg.maxRounds > 0 || !limits.isEmpty()) {
            sb.append(" These limits count, so where they stop a game does not depend on the machine.");
        }
        if (cfg.maxPermanents == 0 || cfg.maxActionsPerTurn == 0) {
            sb.append(" Switched off: ").append(cfg.maxPermanents == 0 ? "the board limit" : "")
                    .append(cfg.maxPermanents == 0 && cfg.maxActionsPerTurn == 0 ? " and " : "")
                    .append(cfg.maxActionsPerTurn == 0 ? "the action (loop) limit" : "")
                    .append("; a runaway game then ends only by a manual stop or the timeout.");
        }
        return sb.append(' ').toString();
    }

    /**
     * A single two-to-four-player match using the tournament engine, without the 16-deck qualification. Entrant i sits in
     * seat i and seat 0 takes the first turn; a deck may appear twice under different names (a mirror). Each entrant's
     * {@link TournamentConfig.Entry#aiSearch} sets Monte Carlo for that player only.
     */
    public static GameRecord quickMatch(TournamentConfig cfg, Path dir, GameWatch watch) throws IOException {
        if (cfg.entrants.size() < 2 || cfg.entrants.size() > 4) {
            throw new IllegalArgumentException("Select two to four entrants.");
        }
        if (cfg.entrants.stream().map(e -> e.name).distinct().count() != cfg.entrants.size()) {
            throw new IllegalArgumentException("Entrant names must be unique.");
        }
        cfg.validateLimits();
        List<Entrant> ents = loadEntrants(cfg);
        List<Integer> seats = new ArrayList<>();
        for (int i = 0; i < ents.size(); i++) {
            seats.add(i);
        }
        GameRecord rec = new GameRecord();
        rec.stage = "match";
        rec.seed = cfg.baseSeed;
        rec.seats = seats;
        java.nio.file.Files.createDirectories(dir);
        Json.write(dir.resolve("config.json"), cfg);
        play(rec, cfg, ents, dir, watch);
        Json.write(dir.resolve("game.json"), rec);
        return rec;
    }

    /** Plays one tournament game into a copy, then publishes the finished record under the lock (the UI reads records while games run). */
    private static void playJob(GameRecord j, TournamentConfig cfg, List<Entrant> ents, Path logs, TournamentResult r, long t0,
                                Consumer<TournamentResult> onProgress) throws IOException {
        GameRecord res = job(j.stage, j.pod, j.game, j.seed, j.seats);
        GameWatch w = new GameWatch(title(res), seatNames(res, ents), false);
        String liveKey = key(res);
        if (r.live != null) {
            r.live.put(liveKey, w);
        }
        try {
            play(res, cfg, ents, logs, w);
        } finally {
            if (r.live != null) {
                r.live.remove(liveKey);
            }
        }
        synchronized (r) {
            j.end = res.end;
            j.winner = res.winner;
            j.points = res.points;
            j.placement = res.placement;
            j.eliminatedOnTurn = res.eliminatedOnTurn;
            j.gameTurns = res.gameTurns;
            j.millis = res.millis;
            j.log = res.log;
            j.note = res.note;
            if (!"cancelled".equals(j.end)) {
                r.progress.done++;
            }
            r.progress.current = describe(j, ents);
            r.elapsedMs = System.currentTimeMillis() - t0;
        }
        if (onProgress != null) {
            onProgress.accept(r);
        }
    }

    static void play(GameRecord rec, TournamentConfig cfg, List<Entrant> ents, Path logs) throws IOException {
        play(rec, cfg, ents, logs, null);
    }

    /** Plays one game and fills in the record. */
    static void play(GameRecord rec, TournamentConfig cfg, List<Entrant> ents, Path logs, GameWatch watch) throws IOException {
        GoldfishConfig gc = new GoldfishConfig();
        gc.checkpoints = new ArrayList<>(List.of(1));
        gc.gameTimeoutSeconds = cfg.gameTimeoutSeconds;
        gc.loopCap = 60;
        gc.cancel = cfg.cancel;
        gc.aiPlaysFlaggedCards = cfg.aiPlaysFlaggedCards;
        gc.aiEngines = cfg.aiEngines;
        gc.aiComboTargeting = cfg.aiComboTargeting;
        gc.aiSurePlays = cfg.aiSurePlays;
        gc.aiComboAssembly = cfg.aiComboAssembly;
        gc.aiDeckKnowledge = cfg.aiDeckKnowledge;
        gc.aiMultiplayerWipes = cfg.aiMultiplayerWipes;
        gc.aiTokenFodder = cfg.aiTokenFodder;
        gc.aiOptionalSubs = cfg.aiOptionalSubs;
        gc.aiLifeX = cfg.aiLifeX;
        gc.aiHarmlessEtb = cfg.aiHarmlessEtb;
        gc.aiRepeatModes = cfg.aiRepeatModes;
        gc.aiMadnessPlays = cfg.aiMadnessPlays;
        gc.aiFreeTriggers = cfg.aiFreeTriggers;
        gc.aiSharedDraw = cfg.aiSharedDraw;
        gc.aiUpToTargets = cfg.aiUpToTargets;
        gc.aiAttachCreated = cfg.aiAttachCreated;
        gc.aiLandfallLands = cfg.aiLandfallLands;
        gc.aiOpenDefender = cfg.aiOpenDefender;
        gc.aiThresholds = cfg.aiThresholds;
        gc.aiTapAbilityValue = cfg.aiTapAbilityValue;
        gc.aiTriggerTargets = cfg.aiTriggerTargets;
        gc.aiCostBenefits = cfg.aiCostBenefits;
        gc.aiSequencing = cfg.aiSequencing;
        gc.aiEngineCoverage = cfg.aiEngineCoverage;
        gc.aiComboPieces = cfg.aiComboPieces;
        gc.aiDamageAnyOpponent = cfg.aiDamageAnyOpponent;
        gc.aiSearch = cfg.aiSearch;
        gc.aiSearchRollouts = cfg.aiSearchRollouts;
        gc.aiSearchSelective = cfg.aiSearchSelective;
        TrialContext ctx = new TrialContext(gc, null, Integer.MAX_VALUE, rec.seed, null, false, PodConfig.defaultPilot());
        ctx.podMode = true;
        ctx.startingSeat = 0;
        ctx.maxPermanents = cfg.maxPermanents;
        ctx.maxActionsPerTurn = cfg.maxActionsPerTurn;
        Tracker tracker = new Tracker(ctx, cfg.maxRounds * rec.seats.size());
        tracker.watch = watch;
        ctx.allAiBinder = tracker::bind;
        List<RegisteredPlayer> players = new ArrayList<>();
        for (int id : rec.seats) {
            Entrant e = ents.get(id);
            RegisteredPlayer rp = RegisteredPlayer.forCommander(e.deck);
            BenchLobbyPlayer lp = new BenchLobbyPlayer(e.name, BenchLobbyPlayer.Role.FORGE_AI, ctx);
            lp.setAiProfile(cfg.aiProfile);
            lp.setSearchOverride(cfg.entrants.get(id).aiSearch);
            rp.setPlayer(lp);
            players.add(rp);
        }
        GameRun.Result g = GameRun.play(players, ctx, cfg.gameTimeoutSeconds, cfg.keepLogs);
        rec.millis = g.millis;
        rec.decisionNanos = g.decisionNanos;
        rec.playerDecisions = new java.util.TreeMap<>();
        ctx.playerDecisionNanos.forEach((name, a) -> rec.playerDecisions.put(name, new double[] {a[0], a[1] / 1e6}));
        rec.gameTurns = tracker.gameTurns;
        Game game = ctx.game;
        if (game != null && rec.seats.stream().anyMatch(id -> cfg.entrants.get(id).usesSearch(cfg.aiSearch))) {
            List<Player> seated = game.getRegisteredPlayers();
            rec.monteCarlo = new boolean[seated.size()];
            for (int i = 0; i < seated.size(); i++) {
                rec.monteCarlo[i] = forge.ai.AiController.flatMcSwitchedOn(seated.get(i));
            }
        }
        if (g.end.startsWith("cancelled")) {
            rec.end = "cancelled";
            if (watch != null) {
                watch.finish(game, rec, ents);
            }
            return;
        }
        if (ctx.turnLimitReached) {
            rec.end = "turn limit";
        } else if (ctx.boardLimitReached) {
            rec.end = "board limit";
            rec.note = ctx.limitNote;
        } else if (ctx.actionLimitReached) {
            rec.end = "action limit";
            rec.note = ctx.limitNote;
        } else if (g.end.startsWith("timeout")) {
            rec.end = "timeout";
            // what the game was doing when time ran out: stuck in a loop, or just slow
            rec.note = BoardLimit.describeTurn(ctx);
        } else if (g.end.startsWith("error") || game == null || game.getOutcome() == null) {
            rec.end = "error";
            rec.note = g.end;
        } else if (game.getOutcome().isDraw()) {
            rec.end = "draw";
        } else {
            rec.end = "win";
        }
        if (!rec.end.equals("error")) {
            score(rec, ents, game, tracker);
        }
        if (watch != null) {
            watch.finish(game, rec, ents);
        }
        if (cfg.keepLogs && logs != null) {
            rec.log = rec.stage + "-" + (rec.stage.equals("semifinal") ? POD_NAMES[rec.pod] : String.valueOf(rec.pod + 1))
                    + "-g" + (rec.game + 1) + "-seed" + rec.seed + ".txt.gz";
            GoldfishRunner.writeLog(logs.resolve(rec.log), g.log);
            if (!g.rng.isEmpty()) {
                // beside the log, not in it: the log's hash stays comparable with runs made without the trace
                final List<String> lines = new ArrayList<>(g.rng.size());
                for (int i = 0; i < g.rng.size(); i++) {
                    lines.add(g.rng.get(i) + "\t" + g.log.get(i));
                }
                GoldfishRunner.writeLog(logs.resolve(rec.log.replace(".txt.gz", ".rng.gz")), lines);
            }
        }
    }

    /** Placements: the winner; then players still in the game, by life; then the eliminated, last out first. */
    static void score(GameRecord rec, List<Entrant> ents, Game game, Tracker tracker) {
        int n = rec.seats.size();
        Map<String, Integer> seatOf = new HashMap<>();
        for (int i = 0; i < n; i++) {
            seatOf.put(ents.get(rec.seats.get(i)).name, i);
        }
        boolean natural = rec.end.equals("win") || rec.end.equals("draw");
        Map<String, Integer> lostAt = new HashMap<>(tracker.lostAt);
        Map<String, Integer> lostTurn = new HashMap<>(tracker.lostTurn);
        if (natural) {
            // the last player(s) to lose do so right before the game ends, after the last event the tracker saw
            for (Player p : game.getRegisteredPlayers()) {
                if (p.hasLost() && !lostAt.containsKey(p.getName())) {
                    lostAt.put(p.getName(), tracker.step + 1);
                    lostTurn.put(p.getName(), tracker.gameTurns);
                }
            }
        }
        Integer winnerSeat = null;
        if (rec.end.equals("win") && game.getOutcome().getWinningLobbyPlayer() != null) {
            winnerSeat = seatOf.get(game.getOutcome().getWinningLobbyPlayer().getName());
        }
        List<List<Integer>> groups = new ArrayList<>();
        if (winnerSeat != null) {
            groups.add(List.of(winnerSeat));
            rec.winner = rec.seats.get(winnerSeat);
        }
        // still in the game (turn limit or timeout; or survivors of an alternate win): higher life ranks higher
        TreeMap<Integer, List<Integer>> byLife = new TreeMap<>(Comparator.reverseOrder());
        for (Player p : game.getRegisteredPlayers()) {
            Integer s = seatOf.get(p.getName());
            if (s == null || s.equals(winnerSeat) || lostAt.containsKey(p.getName())) {
                continue;
            }
            byLife.computeIfAbsent(p.getLife(), k -> new ArrayList<>()).add(s);
        }
        groups.addAll(byLife.values());
        TreeMap<Integer, List<Integer>> byStep = new TreeMap<>(Comparator.reverseOrder());
        for (Map.Entry<String, Integer> e : lostAt.entrySet()) {
            Integer s = seatOf.get(e.getKey());
            if (s != null && !s.equals(winnerSeat)) {
                byStep.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(s);
            }
        }
        groups.addAll(byStep.values());
        rec.points = new double[n];
        rec.placement = new double[n];
        rec.eliminatedOnTurn = new int[n];
        int pos = 0;
        for (List<Integer> grp : groups) {
            double pts = 0;
            double place = 0;
            for (int k = 0; k < grp.size(); k++) {
                pts += pos + k < POINTS.length ? POINTS[pos + k] : 0;
                place += pos + k + 1;
            }
            for (int s : grp) {
                rec.points[s] = pts / grp.size();
                rec.placement[s] = place / grp.size();
            }
            pos += grp.size();
        }
        for (Map.Entry<String, Integer> e : lostTurn.entrySet()) {
            Integer s = seatOf.get(e.getKey());
            if (s != null) {
                rec.eliminatedOnTurn[s] = e.getValue();
            }
        }
    }

    /** Turn limit and elimination order. */
    static final class Tracker {
        private final TrialContext ctx;
        private final int maxGameTurns;
        private Game game;
        int step;
        int gameTurns;
        final Map<String, Integer> lostAt = new HashMap<>();
        final Map<String, Integer> lostTurn = new HashMap<>();
        GameWatch watch;

        Tracker(TrialContext ctx, int maxGameTurns) {
            this.ctx = ctx;
            this.maxGameTurns = maxGameTurns;
        }

        void bind(Game g) {
            game = g;
            g.subscribeToEvents(this);
        }

        @Subscribe
        public void onEvent(GameEvent ev) {
            if (watch != null && game != null && !game.isGameOver()) {
                watch.onEvent(game, ev);
            }
            if (BoardLimit.check(ctx, game) || BoardLimit.checkActions(ctx, game, ev)) {
                return;
            }
            if (game == null || game.isGameOver()) {
                return; // a forced end (turn limit, timeout) must not count as eliminations
            }
            if (ev instanceof GameEventTurnBegan tb) {
                if (maxGameTurns > 0 && tb.turnNumber() > maxGameTurns) {
                    ctx.turnLimitReached = true;
                    ctx.log("[bench] Turn limit reached: no winner after " + maxGameTurns + " game turns.");
                    game.setGameOver(GameEndReason.Draw);
                    return;
                }
                gameTurns = tb.turnNumber();
            }
            step++;
            for (Player p : game.getRegisteredPlayers()) {
                if (p.hasLost() && !lostAt.containsKey(p.getName())) {
                    lostAt.put(p.getName(), step);
                    lostTurn.put(p.getName(), gameTurns);
                }
            }
        }
    }

    // ---------------------------------------------------------------- standings

    public static List<Standing> standings(List<Entrant> ents, List<GameRecord> games, long seed) {
        List<Standing> l = new ArrayList<>();
        Random lottery = new Random(seed * 0x2545F4914F6CDD1DL + 3);
        for (Entrant e : ents) {
            Standing s = new Standing();
            s.id = e.id;
            s.name = e.name;
            s.lottery = lottery.nextDouble();
            l.add(s);
        }
        double[] placeSum = new double[ents.size()];
        for (GameRecord g : games) {
            if (g.end == null || g.end.equals("cancelled")) {
                continue;
            }
            for (int i = 0; i < g.seats.size(); i++) {
                Standing s = l.get(g.seats.get(i));
                if (g.points == null) {
                    s.voidGames++;
                    continue;
                }
                s.games++;
                s.seatGames[i]++;
                s.points += g.points[i];
                placeSum[s.id] += g.placement[i];
                if (g.winner != null && g.winner == s.id) {
                    s.wins++;
                }
                // a tie over places p..q counts 1/(q-p+1) toward each of them
                double place = g.placement[i];
                int tied = 0;
                for (int j = 0; j < g.seats.size(); j++) {
                    if (g.placement[j] == place) {
                        tied++;
                    }
                }
                double first = place - (tied - 1) / 2.0;
                for (int k = 0; k < tied; k++) {
                    int idx = (int) Math.round(first + k) - 1;
                    if (idx >= 0 && idx < 4) {
                        s.placements[idx] += 1.0 / tied;
                    }
                }
            }
        }
        for (Standing s : l) {
            s.avgPlacement = s.games == 0 ? 0 : placeSum[s.id] / s.games;
            s.winRate = s.games == 0 ? 0 : s.wins / s.games;
            for (int k = 0; k < 4; k++) {
                s.placements[k] = s.games == 0 ? 0 : s.placements[k] / s.games;
            }
        }
        l.sort(Comparator.comparingDouble((Standing s) -> -s.points)
                .thenComparingDouble(s -> s.games == 0 ? 99 : s.avgPlacement)
                .thenComparingDouble(s -> -s.winRate)
                .thenComparingDouble(s -> s.lottery));
        for (int i = 0; i < l.size(); i++) {
            l.get(i).qualificationRank = i + 1;
            l.get(i).eliminatedIn = "qualification";
        }
        return l;
    }

    /** Pod winner: most points over the pod's games, then wins, then average placement, then qualification rank. */
    static void decide(Playoff po, Map<Integer, Integer> qualRank) {
        po.totals.clear();
        for (int id : po.entrants) {
            po.totals.put(id, new double[4]);
        }
        for (GameRecord g : po.games) {
            if (g.points == null) {
                continue;
            }
            for (int i = 0; i < g.seats.size(); i++) {
                double[] t = po.totals.get(g.seats.get(i));
                t[0] += g.points[i];
                t[1] += g.winner != null && g.winner.equals(g.seats.get(i)) ? 1 : 0;
                t[2] += g.placement[i];
                t[3] += 1;
            }
        }
        Comparator<Integer> byPoints = Comparator.comparingDouble(id -> -po.totals.get(id)[0]);
        Comparator<Integer> byWins = Comparator.comparingDouble(id -> -po.totals.get(id)[1]);
        Comparator<Integer> byPlace = Comparator.comparingDouble(id -> {
            double[] t = po.totals.get(id);
            return t[3] == 0 ? 99 : t[2] / t[3];
        });
        Comparator<Integer> bySeed = Comparator.comparingInt(qualRank::get);
        po.order = new ArrayList<>(po.entrants);
        po.order.sort(byPoints.thenComparing(byWins).thenComparing(byPlace).thenComparing(bySeed));
        po.winner = po.order.get(0);
        int a = po.order.get(0);
        int b = po.order.get(1);
        po.decidedBy = byPoints.compare(a, b) != 0 ? "points" : byWins.compare(a, b) != 0 ? "tiebreak: wins"
                : byPlace.compare(a, b) != 0 ? "tiebreak: average placement" : "tiebreak: higher qualification seed";
    }

    static void finalRanks(TournamentResult r) {
        Map<Integer, Standing> byId = new HashMap<>();
        for (Standing s : r.standings) {
            byId.put(s.id, s);
        }
        int rank = 1;
        for (int id : r.grandFinal.order) {
            Standing s = byId.get(id);
            s.finalRank = rank++;
            s.eliminatedIn = s.finalRank == 1 ? "champion" : "final";
        }
        List<Integer> semiLosers = new ArrayList<>();
        Map<Integer, double[]> semiTotals = new HashMap<>();
        for (Playoff po : r.semifinals) {
            for (int id : po.order) {
                if (!id_equals(id, po.winner)) {
                    semiLosers.add(id);
                    semiTotals.put(id, po.totals.get(id));
                }
            }
        }
        semiLosers.sort(Comparator.comparingDouble((Integer id) -> -semiTotals.get(id)[0])
                .thenComparingDouble(id -> -semiTotals.get(id)[1])
                .thenComparingDouble(id -> semiTotals.get(id)[3] == 0 ? 99 : semiTotals.get(id)[2] / semiTotals.get(id)[3])
                .thenComparingInt(id -> byId.get(id).qualificationRank));
        for (int id : semiLosers) {
            Standing s = byId.get(id);
            s.finalRank = rank++;
            s.eliminatedIn = "semifinal";
        }
        for (Standing s : r.standings) {
            if (s.finalRank == 0) {
                s.finalRank = rank++;
            }
        }
    }

    private static boolean id_equals(Integer a, Integer b) {
        return Objects.equals(a, b);
    }

    static void summarizeRun(TournamentResult r, TournamentConfig cfg) {
        r.totalGames = 0;
        r.gamesByEnd.clear();
        for (GameRecord g : allGames(r)) {
            if (g.end == null || g.end.equals("cancelled")) {
                continue;
            }
            r.totalGames++;
            r.gamesByEnd.merge(g.end, 1, Integer::sum);
        }
        r.method.clear();
        r.method.add("Every seat is piloted by Forge's AI (" + cfg.aiProfile + " profile); all decks are evaluated the same way. "
                + "These are results between these decks under Forge's AI, not predictions of real-table play.");
        if (r.design != null) {
            r.method.add("Qualification: " + r.design.method + " Seats are assigned so each deck's seat counts stay even (seat 1 takes the first turn); "
                    + "per-deck seat counts range " + r.design.seatGamesMin + "–" + r.design.seatGamesMax
                    + ". Pairs of decks met " + r.design.pairMeetingsMin + "–" + r.design.pairMeetingsMax + " times (mean "
                    + String.format("%.2f", r.design.pairMeetingsMean) + ").");
        }
        r.method.add("Scoring: 3/2/1/0 points for 1st/2nd/3rd/4th. 1st is the winner; then players still in the game, by life total; "
                + "then eliminated players, last out first. Players who drop out at the same moment, or end with the same life, share "
                + "the places they span (two tied for 2nd and 3rd get 1.5 points each).");
        r.method.add("Ranking: qualification points, then average placement (lower is better), then win rate, then a seeded lottery.");
        r.method.add("Semifinals: pods A (1, 8, 9, 16), B (2, 7, 10, 15), C (3, 6, 11, 14), D (4, 5, 12, 13). Each semifinal and the grand final play "
                + cfg.playoffGames + " game(s) with the seats rotated each game" + (cfg.playoffGames % 4 == 0 ? " (every deck sits in every seat equally often)" : "")
                + "; the pod winner has the most points, then most wins, then the best average placement, then the higher qualification seed.");
        r.method.add(gameEndText(cfg)
                + (cfg.gameTimeoutSeconds == 0 ? "The wall-clock game timeout is disabled. "
                : "A game over " + cfg.gameTimeoutSeconds + " s of computer time is stopped as a timeout and scored the same way; this safety net depends on the machine. ")
                + "Games that crash are void (no points) and listed.");
        r.method.add("Seeds: qualification pod i uses seed " + cfg.baseSeed + " + i; semifinal pod p game g uses " + cfg.baseSeed
                + " + 10,000,000 + 1000p + g; final game g uses " + cfg.baseSeed + " + 20,000,000 + g. The seed sets the shuffles and "
                + "every random choice, so any game can be replayed exactly.");
        r.method.add(cfg.aiPlaysFlaggedCards
                ? "Cards Forge marks as hard for its AI are played by its heuristic AI for every deck (patches/forge/0004)."
                : "Cards Forge marks as hard for its AI are never played (stock Forge with its Monte Carlo search off).");
        if (cfg.entrants.stream().anyMatch(e -> e.usesSearch(cfg.aiSearch))) {
            r.method.add("Monte Carlo is enabled for: " + cfg.entrants.stream().filter(e -> e.usesSearch(cfg.aiSearch)).map(e -> e.name).collect(java.util.stream.Collectors.joining(", ")) + (cfg.aiSearchRollouts > 0
                    ? ". Counted search budget (" + cfg.aiSearchRollouts + " rollouts a decision): the games replay from their seeds."
                    : ". Wall-clock search budgets mean these games are NOT reproducible from their seeds.")
                    + (cfg.aiSearchSelective ? " Selective Monte Carlo (prototype) is on." : ""));
        }
        r.limitations.clear();
        if (r.design != null && !r.design.exhaustive) {
            r.limitations.add("Not exhaustive: " + r.design.pods + " of " + r.design.combinations + " possible pods were played ("
                    + String.format("%.1f%%", 100.0 * r.design.pods / r.design.combinations) + "), " + r.design.distinctPods + " of them distinct"
                    + (r.design.distinctPods < r.design.pods ? " (the even-play constraint forced " + (r.design.pods - r.design.distinctPods) + " repeats)" : "")
                    + ". Every deck played the same number of pods, but not every combination of opponents.");
        }
        r.limitations.add("One game per qualification pod: Commander games have high variance, so small differences in points are not meaningful. "
                + "The per-deck placement distribution and win rate show how consistent a result is.");
        if (cfg.playoffGames < 4) {
            r.limitations.add("Playoff pods play " + cfg.playoffGames + " game(s), fewer than one per seat: seat order can decide a pod.");
        }
        int unfinished = r.gamesByEnd.getOrDefault("turn limit", 0) + r.gamesByEnd.getOrDefault("timeout", 0)
                + r.gamesByEnd.getOrDefault("board limit", 0) + r.gamesByEnd.getOrDefault("action limit", 0);
        if (unfinished > 0) {
            r.limitations.add(unfinished + " game(s) had no winner (turn, board or action limit, or timeout) and were scored by life total.");
            // say what each runaway game was doing: one card looping, or a long turn (see BoardLimit.describeTurn)
            for (GameRecord g : allGames(r)) {
                if (g.note != null && ("board limit".equals(g.end) || "action limit".equals(g.end) || "timeout".equals(g.end))) {
                    r.limitations.add("  " + title(g) + ", " + g.end + ": " + g.note + ".");
                }
            }
        }
        int timeouts = r.gamesByEnd.getOrDefault("timeout", 0);
        if (timeouts > 0) {
            r.limitations.add(timeouts + " game(s) hit the " + cfg.gameTimeoutSeconds + " s safety net. Where that stops a game depends on the "
                    + "machine's speed and load, so on another machine those games, and results that depend on them, can differ.");
        }
        int errors = r.gamesByEnd.getOrDefault("error", 0);
        if (errors > 0) {
            r.limitations.add(errors + " game(s) failed inside Forge and are void (no points for anyone).");
        }
        r.limitations.add("Precon lists are Forge's community transcriptions, used unmodified.");
    }
}
