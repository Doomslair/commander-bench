package bench;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

import com.google.common.eventbus.Subscribe;

import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.game.Game;
import forge.game.event.GameEvent;
import forge.game.event.GameEventPlayerDamaged;
import forge.game.event.GameEventTurnBegan;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.player.RegisteredPlayer;

/**
 * Phase 2: the deck under test plays real games against official Commander precons (as transcribed in Forge's
 * res/quest/commanderprecons), all opponents piloted by Forge's AI. Pod selection, seating and shuffles are derived
 * from the trial seed, so the same benchmark can be re-run exactly.
 *
 * Results are performance against those decks and those AI pilots, not real-table win rates.
 */
public final class PodRunner {
    private PodRunner() { }

    public static final class PodTrial {
        public long seed;
        public List<String> seats = new ArrayList<>();
        public int pilotSeat;
        public String result; // win / loss / draw / timeout / error
        public String winner;
        public String reason;
        public int gameTurns;
        public int pilotTurns;
        public int damageDealtByPilot;
        public Map<Integer, Map<String, Double>> checkpoints = new TreeMap<>();
        public long millis;
        public String log;
        /** Uses of the deck's "hard for the AI" cards in this game: "Card — cast/ability/mana ability" -> count. */
        public Map<String, Integer> flaggedUse = new TreeMap<>();
    }

    public static final class OpponentRecord {
        public String deck;
        public int games;
        public int pilotWins;
    }

    public static final class PodSummary {
        public int games;
        public int wins;
        public int losses;
        public int draws;
        public int timeoutsOrErrors;
        /** Games still going at the turn limit (no winner). */
        public int turnLimit;
        public double winRate;
        public double winRateLow95;
        public double winRateHigh95;
        public Stats gameLengthPilotTurns;
        public Stats winTurnPilotTurns;
        public Map<String, Map<Integer, Stats>> checkpoints = new LinkedHashMap<>();
        public Map<Integer, double[]> winsBySeat = new TreeMap<>();
        public List<OpponentRecord> byOpponent = new ArrayList<>();
        /** "Card — kind" -> {total uses, games with at least one use}. */
        public Map<String, int[]> flaggedUse = new TreeMap<>();
    }

    public static final class PodResult {
        public String id;
        public String kind = "pods";
        public String label;
        public String created;
        public String status = "queued";
        public String error;
        public GoldfishRunner.Progress progress = new GoldfishRunner.Progress();
        public long elapsedMs;
        public Map<String, Object> engine = new LinkedHashMap<>();
        public GoldfishRunner.DeckInfo deck;
        public PodConfig config;
        public int poolSize;
        public List<String> pool = new ArrayList<>();
        public List<String> assumptions = new ArrayList<>();
        public List<PodTrial> trials = new ArrayList<>();
        public PodSummary summary;
    }

    static File preconDir() {
        return new File("res/quest/commanderprecons");
    }

    /** Forge's official Commander precon list, sorted by title (the order seeds index into). */
    public static List<File> pool(List<String> filter) {
        File[] files = preconDir().listFiles((d, n) -> n.endsWith(".dck"));
        List<File> l = new ArrayList<>(files == null ? List.of() : Arrays.asList(files));
        l.sort(Comparator.comparing(File::getName));
        if (filter != null && !filter.isEmpty()) {
            l.removeIf(f -> filter.stream().noneMatch(s -> f.getName().toLowerCase(Locale.ROOT).contains(s.toLowerCase(Locale.ROOT))));
        }
        return l;
    }

    /** Seeded pod: distinct precons and a seat order. Returns titles in seat order with "PILOT" for the deck under test. */
    static List<String> pod(List<File> pool, int opponents, long seed) {
        Random r = new Random(seed * 0x2545F4914F6CDD1DL + 101);
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < pool.size(); i++) {
            idx.add(i);
        }
        List<String> seats = new ArrayList<>();
        for (int i = 0; i < opponents; i++) {
            int k = r.nextInt(idx.size());
            seats.add(pool.get(idx.remove(k)).getName());
        }
        seats.add("PILOT");
        for (int i = seats.size() - 1; i > 0; i--) {
            Collections.swap(seats, i, r.nextInt(i + 1));
        }
        return seats;
    }

    public static List<String> assumptions(PodConfig cfg, int poolSize) {
        List<String> a = new ArrayList<>();
        a.add("Performance against these decks and these pilots, not a real-table win rate.");
        a.add("Opponents: " + cfg.opponents + " distinct official Commander precons per pod, unmodified as transcribed in Forge (res/quest/commanderprecons), drawn from "
                + poolSize + " decks" + (cfg.poolFilter.isEmpty() ? "" : " matching " + cfg.poolFilter) + ". All are piloted by Forge's AI ("
                + cfg.opponentProfile + " profile).");
        a.add("Seeded: the seed picks the pod, the seating (turn order starts at seat 1) and every shuffle. Re-running the same seed replays the same game.");
        a.add("Pilot (your deck): " + cfg.pilot.describe() + ". Pinger rule: untapped creatures with a damage tap ability are used at the end step before your turn — on a creature they can kill, otherwise on the opponent with the lowest life.");
        a.add("A game with no winner after " + cfg.maxRounds + " rounds ends at the turn limit (shown separately, not as a loss or a win). "
                + "Games that run longer than " + cfg.gameTimeoutSeconds + " s of computer time are stopped as timeouts (also separate); "
                + "unlike the turn limit, where that stops a game depends on the machine.");
        a.add(cfg.aiPlaysFlaggedCards
                ? "Cards Forge marks as hard for its AI (AI:RemoveDeck:All) are played by Forge's heuristic AI, for every seat (patches/forge/0004). Stock Forge plays them only with its Monte Carlo search."
                : "Cards Forge marks as hard for its AI are never cast or activated by any seat (stock Forge behaviour with its Monte Carlo search off).");
        a.add(cfg.aiSearch
                ? "Forge's full AI search (Monte Carlo rollouts) is ON: stronger play, but its budget is wall-clock time, so these results are NOT reproducible."
                : "Forge's Monte Carlo search is off (it is time-budgeted); every decision comes from Forge's deterministic heuristics.");
        a.add("Win rate: wins / finished games (won, lost or drawn). Interval: Wilson 95%.");
        return a;
    }

    public static PodResult run(DeckImport.Result deck, PodConfig cfg, Path runDir, PodResult r, Consumer<PodResult> onProgress)
            throws IOException {
        cfg.validate();
        long t0 = System.currentTimeMillis();
        r.status = "running";
        r.config = cfg;
        cfg.aiInformationAccess = cfg.aiDeckKnowledge ? DeckKnowledge.source() : "none";
        r.engine.put("name", "Forge");
        r.engine.put("version", ForgeRuntime.forgeVersion());
        r.engine.put("commit", System.getProperty("bench.forgeCommit", "unknown"));
        r.engine.put("cards", ForgeRuntime.cardCount());
        r.engine.put("where", "Local JVM (Java " + System.getProperty("java.version") + ") on " + System.getProperty("os.name"));
        GoldfishConfig gc = new GoldfishConfig();
        gc.unsupportedPolicy = "block";
        r.deck = GoldfishRunner.deckInfo(deck, gc);
        List<File> pool = pool(cfg.poolFilter);
        r.poolSize = pool.size();
        for (File f : pool) {
            r.pool.add(f.getName().replace(".dck", ""));
        }
        r.assumptions = assumptions(cfg, pool.size());
        if (!deck.unsupported.isEmpty()) {
            r.status = "blocked";
            r.error = deck.unsupported.size() + " card(s) are not supported by Forge; pod games need the full deck.";
            return r;
        }
        if (deck.commanders.isEmpty()) {
            r.status = "blocked";
            r.error = "No commander found in the list.";
            return r;
        }
        if (pool.size() < cfg.opponents) {
            r.status = "blocked";
            r.error = "Only " + pool.size() + " precons match the filter.";
            return r;
        }
        Deck pilotDeck = DeckImport.toForgeDeck(deck);
        Set<String> flagged = new HashSet<>(deck.aiLimited);
        Map<String, Deck> precons = new HashMap<>();
        for (File f : pool) {
            precons.put(f.getName(), DeckSerializer.fromFile(f));
        }
        Path logs = runDir.resolve("logs");
        Files.createDirectories(logs);
        r.progress.total = cfg.trials;
        r.trials = new ArrayList<>();
        for (int i = 0; i < cfg.trials; i++) {
            PodTrial t = new PodTrial();
            t.seed = cfg.baseSeed + i;
            t.seats = pod(pool, cfg.opponents, t.seed);
            t.pilotSeat = t.seats.indexOf("PILOT") + 1;
            r.trials.add(t);
        }
        ExecutorService exec = Executors.newFixedThreadPool(cfg.threads);
        try {
            List<Future<?>> fs = new ArrayList<>();
            for (PodTrial t : r.trials) {
                fs.add(exec.submit(() -> {
                    if (Cancel.requested(cfg.cancel)) {
                        t.result = "cancelled";
                        return null;
                    }
                    playOne(t, pilotDeck, precons, cfg, logs, flagged);
                    synchronized (r) {
                        r.progress.done++;
                        r.progress.current = "seed " + t.seed + ": " + t.result + (t.winner != null ? " (" + t.winner + ")" : "");
                        r.elapsedMs = System.currentTimeMillis() - t0;
                    }
                    if (onProgress != null) {
                        onProgress.accept(r);
                    }
                    return null;
                }));
            }
            for (Future<?> f : fs) {
                try {
                    f.get();
                } catch (ExecutionException e) {
                    throw new IOException("pod game failed: " + e.getCause(), e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted");
                }
            }
        } finally {
            exec.shutdownNow();
        }
        boolean cancelled = r.trials.removeIf(t -> "cancelled".equals(t.result));
        r.summary = summarize(r);
        r.elapsedMs = System.currentTimeMillis() - t0;
        r.status = cancelled ? "cancelled" : "done";
        if (cancelled) {
            r.assumptions.add("Stopped early: " + r.trials.size() + " of " + cfg.trials + " games were played; results cover those games only.");
        }
        return r;
    }

    static void playOne(PodTrial t, Deck pilotDeck, Map<String, Deck> precons, PodConfig cfg, Path logs, Set<String> flagged)
            throws IOException {
        GoldfishConfig gc = new GoldfishConfig();
        gc.checkpoints = new ArrayList<>(cfg.checkpoints);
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
        TrialContext ctx = new TrialContext(gc, null, Integer.MAX_VALUE, t.seed, null, false, cfg.pilot);
        ctx.podMode = true;
        ctx.startingSeat = 0;
        List<RegisteredPlayer> players = new ArrayList<>();
        for (String s : t.seats) {
            RegisteredPlayer rp;
            if (s.equals("PILOT")) {
                rp = RegisteredPlayer.forCommander(pilotDeck);
                rp.setPlayer(new BenchLobbyPlayer("Pilot", BenchLobbyPlayer.Role.PILOT, ctx));
            } else {
                rp = RegisteredPlayer.forCommander(precons.get(s));
                BenchLobbyPlayer lp = new BenchLobbyPlayer(s.replace(".dck", ""), BenchLobbyPlayer.Role.FORGE_AI, ctx);
                lp.setAiProfile(cfg.opponentProfile);
                rp.setPlayer(lp);
            }
            players.add(rp);
        }
        PodTracker tracker = new PodTracker(ctx, cfg.checkpoints, cfg.maxRounds * t.seats.size(), flagged);
        ctx.podTracker = tracker;
        GameRun.Result g = GameRun.play(players, ctx, cfg.gameTimeoutSeconds, cfg.keepLogs);
        t.millis = g.millis;
        t.gameTurns = tracker.gameTurns;
        t.pilotTurns = tracker.pilotTurns;
        t.damageDealtByPilot = tracker.damage;
        tracker.finish();
        t.checkpoints = tracker.checkpoints;
        t.flaggedUse = tracker.flaggedUse;
        Game game = ctx.game;
        if (ctx.turnLimitReached) {
            t.result = "turn limit";
            t.reason = "no winner after " + cfg.maxRounds + " rounds";
        } else if (ctx.boardLimitReached) {
            t.result = "turn limit";
            t.reason = "board limit: over " + BoardLimit.MAX_PERMANENTS + " permanents on the battlefield";
        } else if (ctx.actionLimitReached) {
            t.result = "turn limit";
            t.reason = "action limit: over " + BoardLimit.MAX_ACTIONS_PER_TURN + " actions in one turn";
        } else if (g.end.startsWith("cancelled")) {
            t.result = "cancelled";
            return;
        } else if (g.end.startsWith("timeout")) {
            t.result = "timeout";
        } else if (g.end.startsWith("error")) {
            t.result = "error";
            t.reason = g.end;
        } else if (game != null && game.getOutcome() != null) {
            var outcome = game.getOutcome();
            if (outcome.isDraw()) {
                t.result = "draw";
            } else {
                var w = outcome.getWinningLobbyPlayer();
                t.winner = w == null ? null : w.getName();
                t.result = "Pilot".equals(t.winner) ? "win" : "loss";
            }
            t.reason = String.valueOf(outcome.getWinCondition());
        } else {
            t.result = "error";
            t.reason = "no outcome";
        }
        if (cfg.keepLogs) {
            t.log = t.seed + "-pod.txt.gz";
            GoldfishRunner.writeLog(logs.resolve(t.log), g.log);
        }
    }

    public static PodSummary summarize(PodResult r) {
        PodSummary s = new PodSummary();
        List<Double> lengths = new ArrayList<>();
        List<Double> winTurns = new ArrayList<>();
        Map<String, OpponentRecord> byOpp = new TreeMap<>();
        for (PodTrial t : r.trials) {
            if (t.result == null || t.result.equals("cancelled")) {
                continue;
            }
            s.games++;
            switch (t.result) {
                case "win":
                    s.wins++;
                    winTurns.add((double) t.pilotTurns);
                    break;
                case "loss":
                    s.losses++;
                    break;
                case "draw":
                    s.draws++;
                    break;
                case "turn limit":
                    s.turnLimit++;
                    break;
                default:
                    s.timeoutsOrErrors++;
            }
            t.flaggedUse.forEach((k, v) -> {
                int[] u = s.flaggedUse.computeIfAbsent(k, x -> new int[2]);
                u[0] += v;
                u[1] += v > 0 ? 1 : 0;
            });
            if (t.result.equals("win") || t.result.equals("loss") || t.result.equals("draw")) {
                lengths.add((double) t.pilotTurns);
                double[] seat = s.winsBySeat.computeIfAbsent(t.pilotSeat, k -> new double[2]);
                seat[0] += t.result.equals("win") ? 1 : 0;
                seat[1] += 1;
            }
            for (String seat : t.seats) {
                if (seat.equals("PILOT")) {
                    continue;
                }
                OpponentRecord o = byOpp.computeIfAbsent(seat.replace(".dck", ""), k -> {
                    OpponentRecord x = new OpponentRecord();
                    x.deck = k;
                    return x;
                });
                o.games++;
                if (t.result.equals("win")) {
                    o.pilotWins++;
                }
            }
        }
        int completed = s.wins + s.losses + s.draws;
        s.winRate = completed == 0 ? 0 : (double) s.wins / completed;
        double[] ci = wilson(s.wins, completed);
        s.winRateLow95 = ci[0];
        s.winRateHigh95 = ci[1];
        s.gameLengthPilotTurns = Stats.of(lengths);
        s.winTurnPilotTurns = Stats.of(winTurns);
        s.byOpponent = new ArrayList<>(byOpp.values());
        for (String key : List.of("pilot.life", "pilot.damageDealt", "pilot.boardPower", "opponents.alive")) {
            Map<Integer, Stats> m = new TreeMap<>();
            for (int cp : r.config.checkpoints) {
                List<Double> v = new ArrayList<>();
                for (PodTrial t : r.trials) {
                    Map<String, Double> c = t.checkpoints.get(cp);
                    if (c != null) {
                        v.add(c.getOrDefault(key, 0.0));
                    }
                }
                m.put(cp, Stats.of(v));
            }
            s.checkpoints.put(key, m);
        }
        return s;
    }

    static double[] wilson(int k, int n) {
        if (n == 0) {
            return new double[] {0, 0};
        }
        double z = 1.96;
        double p = (double) k / n;
        double den = 1 + z * z / n;
        double centre = (p + z * z / (2 * n)) / den;
        double half = z * Math.sqrt(p * (1 - p) / n + z * z / (4.0 * n * n)) / den;
        return new double[] {Math.max(0, centre - half), Math.min(1, centre + half)};
    }

    /** Pod-game metrics: damage dealt by the pilot's sources, life, board, opponents alive. */
    public static final class PodTracker {
        private final TrialContext ctx;
        int damage;
        int gameTurns;
        int pilotTurns;
        private PlayerView last;
        private final List<Integer> checkpointsList;
        final Map<Integer, Map<String, Double>> checkpoints = new TreeMap<>();

        private final int maxGameTurns;
        private final Set<String> flagged;
        final Map<String, Integer> flaggedUse = new TreeMap<>();

        PodTracker(TrialContext ctx, List<Integer> checkpoints, int maxGameTurns, Set<String> flagged) {
            this.ctx = ctx;
            this.checkpointsList = checkpoints;
            this.maxGameTurns = maxGameTurns;
            this.flagged = flagged == null ? Set.of() : flagged;
        }

        private boolean pilotControls(String name) {
            for (forge.game.card.Card c : ctx.pilot.getCardsIn(forge.game.zone.ZoneType.Battlefield)) {
                if (c.getName().equals(name)) {
                    return true;
                }
            }
            return false;
        }

        private void used(String card, String kind) {
            flaggedUse.merge(card + " — " + kind, 1, Integer::sum);
        }

        void bind(Game g) {
            g.subscribeToEvents(this);
        }

        private boolean isPilot(PlayerView pv) {
            return pv != null && ctx.pilot != null && pv.getId() == ctx.pilot.getId();
        }

        @Subscribe
        public void onEvent(GameEvent ev) {
            if (BoardLimit.check(ctx, ctx.game) || BoardLimit.checkActions(ctx, ctx.game, ev)) {
                return;
            }
            if (!flagged.isEmpty() && ev instanceof forge.game.event.GameEventSpellAbilityCast c && c.sa() != null
                    && c.sa().getHostCard() != null && flagged.contains(c.sa().getHostCard().getName())
                    && c.si() != null && !c.si().isTrigger() && isPilot(c.si().getActivatingPlayer())) {
                used(c.sa().getHostCard().getName(), c.sa().isSpell() ? "cast" : "ability");
            } else if (!flagged.isEmpty() && ev instanceof forge.game.event.GameEventAddLog l
                    && l.type() == forge.game.GameLogEntryType.MANA && ctx.pilot != null) {
                // mana abilities skip the stack: "Phyrexian Tower (54) - Add {B}{B}."
                String m = l.message();
                for (String name : flagged) {
                    if (m.startsWith(name + " (") && pilotControls(name)) {
                        used(name, "mana ability");
                    }
                }
            }
            if (ev instanceof GameEventPlayerDamaged d && d.source() != null && isPilot(d.source().getController())
                    && !isPilot(d.target())) {
                damage += d.amount();
            } else if (ev instanceof GameEventTurnBegan tb) {
                if (maxGameTurns > 0 && tb.turnNumber() > maxGameTurns && ctx.game != null && !ctx.game.isGameOver()) {
                    ctx.turnLimitReached = true;
                    ctx.log("[bench] Turn limit reached: no winner after " + maxGameTurns + " game turns.");
                    ctx.game.setGameOver(forge.game.GameEndReason.Draw);
                    return;
                }
                gameTurns = tb.turnNumber();
                if (isPilot(last) && checkpointsList.contains(pilotTurns)) {
                    snapshot(pilotTurns);
                }
                last = tb.turnOwner();
                if (isPilot(tb.turnOwner())) {
                    pilotTurns++;
                }
            }
        }

        void snapshot(int turn) {
            Player p = ctx.pilot;
            Map<String, Double> m = new LinkedHashMap<>();
            m.put("pilot.life", (double) (p.hasLost() ? 0 : p.getLife()));
            m.put("pilot.damageDealt", (double) damage);
            m.put("pilot.boardPower", (double) (p.hasLost() ? 0 : StateMetrics.board(p)[1]));
            int alive = 0;
            for (Player o : p.getGame().getRegisteredPlayers()) {
                if (o != p && !o.hasLost()) {
                    alive++;
                }
            }
            m.put("opponents.alive", (double) alive);
            checkpoints.put(turn, m);
        }

        void finish() {
            if (ctx.pilot == null) {
                return;
            }
            // carry the final state forward: a finished game stays as it ended
            for (int cp : checkpointsList) {
                if (!checkpoints.containsKey(cp) && cp >= pilotTurns) {
                    snapshot(cp);
                }
            }
        }
    }
}
