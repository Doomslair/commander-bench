package bench;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

/**
 * Speed benchmark: replays a fixed suite of recorded tournament games and reports how long they take. Each game's log is
 * hashed, so comparing a run with a baseline run shows whether a change is exact (every log identical) or changes games.
 * <p>
 * Suite file (JSON): {@code {"config": "path/to/tournament config.json", "games": [{"label": "expensive", "stage":
 * "qualification", "pod": 153, "game": 1, "seed": 154, "seats": [3, 7, 11, 15]}, ...]}}. Pods and seats are as in a
 * tournament's result.json; the config supplies the decks and settings.
 */
public final class SpeedBench {
    private SpeedBench() { }

    public static final class Suite {
        public String config;
        public List<Game> games = new ArrayList<>();
    }

    public static final class Game {
        public String label;
        public String stage;
        public int pod;
        public int game;
        public long seed;
        public List<Integer> seats = new ArrayList<>();
    }

    public static final class GameResult {
        public String key;
        public String label;
        public long seed;
        public double seconds;
        public String end;
        public Integer winner;
        public int gameTurns;
        /** Entrant ids in seat order, and each seat's points (3/2/1/0, ties share; null for a void game). */
        public List<Integer> seats;
        public double[] points;
        /** SHA-256 of the game log: equal hashes mean the same game, decision for decision. */
        public String logSha256;
        /** The log's file name in the run's logs directory. */
        public String log;
        /** Milliseconds of each AI decision by kind, in game order. */
        public Map<String, double[]> decisionMillis;
    }

    public static final class Result {
        public String suite;
        public int threads;
        public String javaVersion;
        public String javaOpts;
        public double wallSeconds;
        /** The run's directory, when known (not saved): used to find where two runs' game logs part. */
        public transient Path dir;
        /** Deck names by entrant id. */
        public List<String> decks = new ArrayList<>();
        public List<GameResult> games = new ArrayList<>();
        /** What the resource engines cost in this run (null when they were off or never looked at a board). */
        public String engineCost;
        /** What the AI seats knew of the decks (see {@link TournamentConfig#aiInformationAccess}). */
        public String informationAccess;
    }

    static String key(Game g) {
        return g.stage + "/" + g.pod + "/" + g.game;
    }

    public static Result run(Path suiteFile, Path out, int threads, String only) throws Exception {
        Suite suite = Json.read(suiteFile, Suite.class);
        TournamentConfig cfg = Json.read(Main.path(suite.config), TournamentConfig.class);
        cfg.keepLogs = true;
        List<TournamentRunner.Entrant> ents = TournamentRunner.loadEntrants(cfg);
        Path logs = out.resolve("logs");
        Files.createDirectories(logs);
        List<Game> todo = new ArrayList<>();
        for (Game g : suite.games) {
            if (only == null || Arrays.asList(only.split(",")).contains(g.label)) {
                todo.add(g);
            }
        }
        Result r = new Result();
        r.dir = out;
        r.suite = suiteFile.toString();
        r.threads = threads;
        r.javaVersion = System.getProperty("java.version") + " (" + System.getProperty("java.vm.name") + ")";
        r.javaOpts = String.join(" ", java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());
        for (TournamentConfig.Entry e : cfg.entrants) {
            r.decks.add(e.name);
        }
        GameResult[] res = new GameResult[todo.size()];
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        long t0 = System.nanoTime();
        List<Future<?>> fs = new ArrayList<>();
        // games are taken from one queue in suite order (put the longest first), so a free thread always takes the next one
        for (int i = 0; i < todo.size(); i++) {
            final int idx = i;
            fs.add(pool.submit(() -> {
                Game g = todo.get(idx);
                TournamentRunner.GameRecord rec = new TournamentRunner.GameRecord();
                rec.stage = g.stage;
                rec.pod = g.pod;
                rec.game = g.game;
                rec.seed = g.seed;
                rec.seats = new ArrayList<>(g.seats);
                TournamentRunner.play(rec, cfg, ents, logs);
                GameResult gr = new GameResult();
                gr.key = key(g);
                gr.label = g.label;
                gr.seed = g.seed;
                gr.seconds = rec.millis / 1000.0;
                gr.end = rec.end;
                gr.winner = rec.winner;
                gr.gameTurns = rec.gameTurns;
                gr.seats = new ArrayList<>(rec.seats);
                gr.points = rec.points;
                gr.logSha256 = rec.log == null ? null : sha256(logs.resolve(rec.log));
                gr.log = rec.log;
                if (rec.decisionNanos != null) {
                    gr.decisionMillis = new TreeMap<>();
                    rec.decisionNanos.forEach((kind, ns) -> {
                        synchronized (ns) {
                            gr.decisionMillis.put(kind, ns.stream().mapToDouble(n -> n / 1e6).toArray());
                        }
                    });
                }
                res[idx] = gr;
                synchronized (SpeedBench.class) {
                    System.out.printf(Locale.ROOT, "%-28s %-12s %8.1f s  %-12s turns %3d%n", gr.key, gr.label, gr.seconds, gr.end, gr.gameTurns);
                }
                return null;
            }));
        }
        for (Future<?> f : fs) {
            f.get();
        }
        pool.shutdown();
        r.wallSeconds = (System.nanoTime() - t0) / 1e9;
        r.games.addAll(Arrays.asList(res));
        r.engineCost = ResourceEngine.costSummary();
        r.informationAccess = GoldfishConfig.onByDefault("bench.deckKnowledge") ? DeckKnowledge.source() : "none";
        Json.write(out.resolve("speed.json"), r);
        return r;
    }

    static String sha256(Path gz) throws IOException {
        try (InputStream in = new GZIPInputStream(Files.newInputStream(gz))) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) {
                md.update(buf, 0, n);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Nearest-rank percentile of sorted values. */
    static double percentile(double[] sorted, double p) {
        if (sorted.length == 0) {
            return Double.NaN;
        }
        int rank = (int) Math.ceil(p / 100.0 * sorted.length);
        return sorted[Math.max(0, Math.min(sorted.length - 1, rank - 1))];
    }

    static String summaryLine(String name, List<GameResult> gs) {
        double[] s = gs.stream().mapToDouble(g -> g.seconds).sorted().toArray();
        double total = Arrays.stream(s).sum();
        return String.format(Locale.ROOT, "%-14s n=%3d  median %7.1f  p90 %7.1f  p95 %7.1f  p99 %7.1f  max %7.1f  total %8.1f s",
                name, s.length, percentile(s, 50), percentile(s, 90), percentile(s, 95), percentile(s, 99),
                s.length == 0 ? Double.NaN : s[s.length - 1], total);
    }

    /** All decisions of one kind across the run's games, sorted (empty if the run did not record them). */
    static double[] decisions(Result r, String kind) {
        return r.games.stream().filter(g -> g.decisionMillis != null && g.decisionMillis.containsKey(kind))
                .flatMapToDouble(g -> Arrays.stream(g.decisionMillis.get(kind))).sorted().toArray();
    }

    static String decisionLine(String name, double[] s) {
        return String.format(Locale.ROOT, "%-18s n=%6d  median %8.1f  p90 %8.1f  p95 %8.1f  p99 %8.1f  max %9.1f ms  total %7.1f s",
                name, s.length, percentile(s, 50), percentile(s, 90), percentile(s, 95), percentile(s, 99),
                s.length == 0 ? Double.NaN : s[s.length - 1], Arrays.stream(s).sum() / 1000);
    }

    /** Per-decision latency of the AI (wall clock, so it includes waiting for the CPU when games run side by side). */
    static void appendDecisions(StringBuilder b, Result r, Result base) {
        final Set<String> kinds = new TreeSet<>();
        for (GameResult g : r.games) {
            if (g.decisionMillis != null) {
                kinds.addAll(g.decisionMillis.keySet());
            }
        }
        if (kinds.isEmpty()) {
            return;
        }
        b.append("Milliseconds per AI decision (all games):\n");
        for (String kind : kinds) {
            b.append("  ").append(decisionLine(kind, decisions(r, kind))).append('\n');
            if (base != null) {
                final double[] old = decisions(base, kind);
                if (old.length > 0) {
                    b.append("  ").append(decisionLine("  baseline", old)).append('\n');
                }
            }
        }
    }

    /** The text report: time percentiles per label and overall, and the comparison with a baseline if one is given. */
    public static String report(Result r, Result base) {
        StringBuilder b = new StringBuilder();
        b.append(String.format(Locale.ROOT, "Speed benchmark: %d games, %d at once, wall time %.1f s, %s%n", r.games.size(), r.threads,
                r.wallSeconds, r.javaVersion));
        if (r.informationAccess != null && !r.informationAccess.equals("none")) {
            b.append("Deck knowledge of the AI seats: ").append(r.informationAccess).append('\n');
        }
        if (r.engineCost != null) {
            b.append("Resource engines: ").append(r.engineCost).append('\n');
        }
        b.append("Seconds per game (computer time of each game):\n");
        Map<String, List<GameResult>> byLabel = new TreeMap<>();
        for (GameResult g : r.games) {
            byLabel.computeIfAbsent(g.label, k -> new ArrayList<>()).add(g);
        }
        for (Map.Entry<String, List<GameResult>> e : byLabel.entrySet()) {
            b.append("  ").append(summaryLine(e.getKey(), e.getValue())).append('\n');
        }
        b.append("  ").append(summaryLine("all", r.games)).append('\n');
        appendDecisions(b, r, base);
        if (base != null) {
            Map<String, GameResult> old = new HashMap<>();
            for (GameResult g : base.games) {
                old.put(g.key, g);
            }
            int same = 0;
            int compared = 0;
            double tNew = 0;
            double tOld = 0;
            List<String> differ = new ArrayList<>();
            List<Double> ratios = new ArrayList<>();
            for (GameResult g : r.games) {
                GameResult o = old.get(g.key);
                if (o == null) {
                    continue;
                }
                compared++;
                boolean identical = Objects.equals(g.logSha256, o.logSha256);
                if (identical) {
                    same++;
                } else {
                    differ.add(String.format(Locale.ROOT, "%s (%s, turn %d -> %s, turn %d)%s", g.key, o.end, o.gameTurns, g.end, g.gameTurns,
                            firstDivergence(base, o, r, g)));
                }
                // time is only comparable when both runs played the game to the same end: the same game, or (for a change
                // that alters games) the same kind of end with the same winner on the same turn; never a timeout
                boolean sameEnd = Objects.equals(g.end, o.end) && Objects.equals(g.winner, o.winner) && g.gameTurns == o.gameTurns;
                if (identical || (sameEnd && !"timeout".equals(g.end))) {
                    tNew += g.seconds;
                    tOld += o.seconds;
                    ratios.add(g.seconds / Math.max(0.001, o.seconds));
                }
            }
            Collections.sort(ratios);
            double[] rs = ratios.stream().mapToDouble(Double::doubleValue).toArray();
            b.append(String.format(Locale.ROOT, "Against the baseline (%s):%n", base.suite));
            b.append(String.format(Locale.ROOT, "  identical game logs: %d of %d%s%n", same, compared,
                    same == compared ? " (exact: every game played the same)" : " (NOT exact: some games played differently)"));
            for (String d : differ) {
                b.append("    differs: ").append(d).append('\n');
            }
            b.append(String.format(Locale.ROOT, "  games that ended the same way: %.1f s -> %.1f s (%+.1f%%); per-game time ratio median %.3f, p10 %.3f, p90 %.3f%n",
                    tOld, tNew, tOld == 0 ? 0 : (tNew / tOld - 1) * 100, percentile(rs, 50), percentile(rs, 10), percentile(rs, 90)));
            b.append(String.format(Locale.ROOT, "  wall time: %.1f s -> %.1f s%n", base.wallSeconds, r.wallSeconds));
            if (same < compared) {
                appendOutcomes(b, r, old);
            }
        }
        return b.toString();
    }

    /**
     * For a change that alters games: how the results moved, with paired tests over the games both runs played. Deck
     * points: the statistic is the sum over decks of the squared change in points; its p-value is the share of random
     * swaps of the two runs' results within games that give at least as large a value. Game length: sign-flip test of
     * the mean change. The random swaps use a fixed seed, so the report is reproducible.
     */
    static void appendOutcomes(StringBuilder b, Result r, Map<String, GameResult> old) {
        List<GameResult[]> pairs = new ArrayList<>();
        for (GameResult g : r.games) {
            GameResult o = old.get(g.key);
            if (o != null && g.points != null && o.points != null && g.seats != null && o.seats != null) {
                pairs.add(new GameResult[] {o, g});
            }
        }
        if (pairs.isEmpty()) {
            b.append("  (no per-seat results recorded: run both builds with this version to compare outcomes)\n");
            return;
        }
        int sameWinner = 0;
        int sameWinnerAndLength = 0;
        int decks = 0;
        for (GameResult[] p : pairs) {
            if (Objects.equals(p[0].winner, p[1].winner)) {
                sameWinner++;
                if (p[0].gameTurns == p[1].gameTurns) {
                    sameWinnerAndLength++;
                }
            }
            for (int id : p[0].seats) {
                decks = Math.max(decks, id + 1);
            }
        }
        double[][] contrib = new double[pairs.size()][decks]; // per game: points in this run minus points in the baseline
        double[] ptsOld = new double[decks];
        double[] ptsNew = new double[decks];
        int[] winsOld = new int[decks];
        int[] winsNew = new int[decks];
        int[] seatWinsOld = new int[4];
        int[] seatWinsNew = new int[4];
        double[] turnDiff = new double[pairs.size()];
        for (int i = 0; i < pairs.size(); i++) {
            GameResult o = pairs.get(i)[0];
            GameResult n = pairs.get(i)[1];
            for (int s = 0; s < o.seats.size(); s++) {
                contrib[i][o.seats.get(s)] -= o.points[s];
                ptsOld[o.seats.get(s)] += o.points[s];
                if (o.winner != null && o.winner.equals(o.seats.get(s))) {
                    winsOld[o.seats.get(s)]++;
                    seatWinsOld[Math.min(s, 3)]++;
                }
            }
            for (int s = 0; s < n.seats.size(); s++) {
                contrib[i][n.seats.get(s)] += n.points[s];
                ptsNew[n.seats.get(s)] += n.points[s];
                if (n.winner != null && n.winner.equals(n.seats.get(s))) {
                    winsNew[n.seats.get(s)]++;
                    seatWinsNew[Math.min(s, 3)]++;
                }
            }
            turnDiff[i] = n.gameTurns - o.gameTurns;
        }
        Random rnd = new Random(7);
        final int swaps = 2000;
        double observed = swapStatistic(contrib, null);
        int atLeast = 0;
        for (int k = 0; k < swaps; k++) {
            boolean[] flip = new boolean[pairs.size()];
            for (int i = 0; i < flip.length; i++) {
                flip[i] = rnd.nextBoolean();
            }
            if (swapStatistic(contrib, flip) >= observed - 1e-9) {
                atLeast++;
            }
        }
        double meanTurns = Arrays.stream(turnDiff).sum() / turnDiff.length;
        int turnsAtLeast = 0;
        for (int k = 0; k < swaps; k++) {
            double sum = 0;
            for (double d : turnDiff) {
                sum += rnd.nextBoolean() ? d : -d;
            }
            if (Math.abs(sum) >= Math.abs(meanTurns * turnDiff.length) - 1e-9) {
                turnsAtLeast++;
            }
        }
        b.append(String.format(Locale.ROOT, "Outcomes (%d games in both runs):%n", pairs.size()));
        b.append(String.format(Locale.ROOT, "  same winner: %d; same winner and length: %d%n", sameWinner, sameWinnerAndLength));
        b.append(String.format(Locale.ROOT, "  deck points changed: statistic %.0f, paired permutation p = %.3f (%d swaps)%n", observed,
                (atLeast + 1.0) / (swaps + 1), swaps));
        b.append(String.format(Locale.ROOT, "  game length: mean change %+.2f turns, sign-flip p = %.3f%n", meanTurns, (turnsAtLeast + 1.0) / (swaps + 1)));
        b.append(String.format(Locale.ROOT, "  wins by seat: %s -> %s%n", Arrays.toString(seatWinsOld), Arrays.toString(seatWinsNew)));
        b.append("  deck                                        points before -> after   wins before -> after\n");
        Integer[] order = new Integer[decks];
        for (int i = 0; i < decks; i++) {
            order[i] = i;
        }
        Arrays.sort(order, (x, y) -> Double.compare(ptsOld[y], ptsOld[x]));
        for (int id : order) {
            String name = id < r.decks.size() ? r.decks.get(id) : "deck " + id;
            b.append(String.format(Locale.ROOT, "  %-42.42s %7.1f -> %6.1f %+6.1f   %4d -> %4d%n", name, ptsOld[id], ptsNew[id], ptsNew[id] - ptsOld[id],
                    winsOld[id], winsNew[id]));
        }
    }

    /**
     * Where two logs of the same game part: the first line that differs, with both versions (empty if the logs are not
     * both available). With -Dbench.rngTrace=true in both runs, also the first line at which the random draws so far
     * differ, which can come well before the first visible difference.
     */
    static String firstDivergence(Result ra, GameResult a, Result rb, GameResult b) {
        String na = logName(a);
        String nb = logName(b);
        if (ra.dir == null || rb.dir == null || na == null || nb == null
                || !Files.exists(ra.dir.resolve("logs").resolve(na)) || !Files.exists(rb.dir.resolve("logs").resolve(nb))) {
            return "";
        }
        try {
            List<String> la = readLog(ra.dir.resolve("logs").resolve(na));
            List<String> lb = readLog(rb.dir.resolve("logs").resolve(nb));
            int i = 0;
            while (i < la.size() && i < lb.size() && la.get(i).equals(lb.get(i))) {
                i++;
            }
            StringBuilder s = new StringBuilder(String.format(Locale.ROOT, "%n      first different log line %d of %d/%d:%n        before: %s%n        after:  %s",
                    i + 1, la.size(), lb.size(), i < la.size() ? clip(la.get(i)) : "(end of log)", i < lb.size() ? clip(lb.get(i)) : "(end of log)"));
            Path ta = ra.dir.resolve("logs").resolve(na.replace(".txt.gz", ".rng.gz"));
            Path tb = rb.dir.resolve("logs").resolve(nb.replace(".txt.gz", ".rng.gz"));
            if (Files.exists(ta) && Files.exists(tb)) {
                List<String> xa = readLog(ta);
                List<String> xb = readLog(tb);
                int j = 0;
                while (j < xa.size() && j < xb.size() && xa.get(j).equals(xb.get(j))) {
                    j++;
                }
                s.append(String.format(Locale.ROOT, "%n      random draws first differ at log line %d: %s", j + 1,
                        j < xa.size() ? clip(xa.get(j)) : "(end)"));
            }
            return s.toString();
        } catch (IOException e) {
            return " (logs unreadable: " + e.getMessage() + ")";
        }
    }

    /** The game's log file name; runs recorded before it was saved used TournamentRunner's naming. */
    static String logName(GameResult g) {
        if (g.log != null) {
            return g.log;
        }
        String[] k = g.key.split("/");
        if (k.length != 3 || !k[0].equals("qualification")) {
            return null;
        }
        return "qualification-" + (Integer.parseInt(k[1]) + 1) + "-g" + (Integer.parseInt(k[2]) + 1) + "-seed" + g.seed + ".txt.gz";
    }

    private static String clip(String s) {
        return s.length() > 160 ? s.substring(0, 157) + "..." : s;
    }

    static List<String> readLog(Path gz) throws IOException {
        try (InputStream in = new GZIPInputStream(Files.newInputStream(gz))) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).lines().toList();
        }
    }

    /** Sum over decks of the squared total change, with the games marked in flip counted the other way round. */
    static double swapStatistic(double[][] contrib, boolean[] flip) {
        int decks = contrib.length == 0 ? 0 : contrib[0].length;
        double[] tot = new double[decks];
        for (int i = 0; i < contrib.length; i++) {
            double sign = flip != null && flip[i] ? -1 : 1;
            for (int d = 0; d < decks; d++) {
                tot[d] += sign * contrib[i][d];
            }
        }
        double s = 0;
        for (double t : tot) {
            s += t * t;
        }
        return s;
    }
}
