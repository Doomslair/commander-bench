package bench;

import java.util.*;

import forge.StaticData;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.*;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.util.MyRandom;

/** Runs one seeded Forge game for the benchmark and returns its checkpoints, log and flags. */
public final class GameRun {
    /** Records the random-number draws at each game-log line (Result.rng), for finding where two replays part. */
    static final boolean RNG_TRACE = Boolean.getBoolean("bench.rngTrace");

    private GameRun() { }

    public static final class Result {
        public long seed;
        public String objective;
        public int switchTurn;
        public TreeMap<Integer, Map<String, Double>> checkpoints = new TreeMap<>();
        /** "completed", "pilot lost", "pilot won", "timeout", "error: ..." */
        public String end = "completed";
        public int endedAtPilotTurn;
        public boolean loopDemonstrated;
        public String loopCard;
        public int loopTurn;
        public boolean activationCapHit;
        public String capCard;
        public List<String> openingHand = new ArrayList<>();
        public String openingFingerprint = "";
        public int steeredPlays;
        public long millis;
        public List<String> notes = new ArrayList<>();
        public transient List<String> log = new ArrayList<>();
        /** With -Dbench.rngTrace=true: the game's random-number draws so far at each line of log (to find where two runs part). */
        public transient List<Long> rng = new ArrayList<>();
        /** Nanoseconds of each AI decision by kind (TrialContext.decisionNanos). */
        public transient java.util.Map<String, List<Long>> decisionNanos;
        // pod games
        public String outcome;
        public List<String> seats = new ArrayList<>();
        public String winner;
    }

    private static Deck passiveDeck() {
        var db = StaticData.instance().getCommonCards();
        Deck d = new Deck("Passive opponent");
        d.getOrCreate(DeckSection.Commander).add(db.getCard("Isamaru, Hound of Konda"));
        d.getMain().add(db.getCard("Plains"), 99);
        return d;
    }

    /** Goldfish game: the pilot plus passive opponents. */
    public static Result goldfish(Deck pilotDeck, GoldfishConfig cfg, Objective objective, int switchTurn, long seed,
                                  List<String> libraryOrder) {
        TrialContext ctx = new TrialContext(cfg, objective, switchTurn, seed, libraryOrder,
                objective == Objective.INTERACTION, new PilotPolicy());
        List<RegisteredPlayer> players = new ArrayList<>();
        RegisteredPlayer pilot = RegisteredPlayer.forCommander(pilotDeck);
        pilot.setPlayer(new BenchLobbyPlayer("Pilot", BenchLobbyPlayer.Role.PILOT, ctx));
        players.add(pilot);
        Deck dummy = passiveDeck();
        for (int i = 1; i <= cfg.opponents; i++) {
            RegisteredPlayer rp = RegisteredPlayer.forCommander(dummy);
            rp.setPlayer(new BenchLobbyPlayer("Opponent " + i, BenchLobbyPlayer.Role.PASSIVE, ctx));
            players.add(rp);
        }
        Result r = play(players, ctx, cfg.gameTimeoutSeconds, cfg.keepLogs);
        r.objective = objective == null ? null : objective.key();
        r.switchTurn = switchTurn;
        return r;
    }

    static Result play(List<RegisteredPlayer> players, TrialContext ctx, int timeoutSeconds, boolean keepLog) {
        Result r = new Result();
        r.seed = ctx.seed;
        long t0 = System.currentTimeMillis();
        GameRules rules = new GameRules(GameType.Commander);
        rules.setAppliedVariants(EnumSet.of(GameType.Commander));
        Match match = new Match(rules, players, "bench");
        // The whole game, including its creation, runs on its own thread inside a fresh GameScope (patches/forge/0003):
        // ability ids then do not depend on other games running at the same time in this JVM.
        final java.util.concurrent.atomic.AtomicReference<Game> gameRef = new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.CountDownLatch created = new java.util.concurrent.CountDownLatch(1);
        final Throwable[] failure = new Throwable[1];
        // draws so far when the log had i+1 entries (see Result.rng)
        final List<Long> drawsAtEntry = RNG_TRACE ? java.util.Collections.synchronizedList(new ArrayList<>()) : null;
        Thread t = new Thread(() -> {
            GameScope.begin();
            try {
                MyRandom.setRandom(new Random(ctx.seed));
                Game g = match.createGame();
                if (drawsAtEntry != null) {
                    g.getGameLog().addObserver((o, arg) -> {
                        final int n = g.getGameLog().size();
                        final long draws = MyRandom.callCount();
                        synchronized (drawsAtEntry) {
                            while (drawsAtEntry.size() > n) {
                                drawsAtEntry.remove(drawsAtEntry.size() - 1);
                            }
                            while (drawsAtEntry.size() < n) {
                                drawsAtEntry.add(draws);
                            }
                        }
                    });
                }
                g.setNoGUIUser(); // no UI: skip ability-text view updates
                // Forge's AI stops evaluating after AI_TIMEOUT seconds of wall-clock time and plays what it approved
                // so far, which makes decisions depend on machine load. A deadline far above any real decision keeps
                // games reproducible; the bench's own per-game timeout still stops runaway games (reported as timeouts).
                g.AI_TIMEOUT = Math.max(g.AI_TIMEOUT, Math.max(600, timeoutSeconds));
                // Forge's rollout search is time-budgeted, so it depends on load too: off unless asked for
                g.AI_FLAT_MONTE_CARLO = ctx.config.aiSearch;
                g.AI_FLAT_MONTE_CARLO_MAX = ctx.config.aiSearch; // the desktop game's setting
                g.AI_PLAY_FLAGGED_CARDS = ctx.config.aiPlaysFlaggedCards;
                gameRef.set(g);
                created.countDown();
                match.startGame(g);
            } catch (Throwable e) {
                failure[0] = e;
            } finally {
                created.countDown();
                GameScope.end();
            }
        }, "bench-game-" + ctx.seed);
        t.setDaemon(true);
        t.start();
        try {
            created.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        long deadline = t0 + timeoutSeconds * 1000L;
        boolean cancelled = false;
        try {
            while (t.isAlive()) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    break;
                }
                if (Cancel.requested(ctx.config.cancel)) {
                    cancelled = true;
                    break;
                }
                t.join(Math.min(left, 250));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        boolean timedOut = t.isAlive() && !cancelled;
        Game game = gameRef.get();
        if (t.isAlive() && game != null) {
            game.setGameOver(GameEndReason.Draw);
            t.interrupt();
            try {
                t.join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        r.millis = System.currentTimeMillis() - t0;
        r.decisionNanos = ctx.decisionNanos;
        r.endedAtPilotTurn = ctx.pilotTurn();
        if (ctx.pilot == null) {
            // all-AI game (tournament): no pilot outcome to read, but cancels, timeouts and crashes still count
            if (cancelled) {
                r.end = "cancelled";
            } else if (timedOut) {
                r.end = "timeout after " + timeoutSeconds + "s";
            } else if (failure[0] != null) {
                r.end = "error: " + failure[0];
            }
        }
        if (failure[0] != null) {
            System.err.println("[bench] game seed " + ctx.seed + " failed inside Forge:");
            failure[0].printStackTrace();
        }
        if (!ctx.finishedNormally && ctx.pilot != null) {
            if (cancelled) {
                r.end = "cancelled";
            } else if (timedOut) {
                r.end = "timeout after " + timeoutSeconds + "s";
            } else if (failure[0] != null) {
                r.end = "error: " + failure[0];
            } else if (game != null && game.getOutcome() != null) {
                Player pilot = ctx.pilot;
                if (game.getOutcome().isWinner(pilot.getRegisteredPlayer())) {
                    r.end = "pilot won the game";
                } else if (pilot.hasLost()) {
                    r.end = "pilot lost the game (" + pilot.getOutcome() + ")";
                } else {
                    r.end = "game ended: " + game.getOutcome().getWinCondition();
                }
            }
            if (ctx.objective != null) {
                ctx.tracker.finishEarly();
            }
        }
        r.checkpoints = ctx.tracker.checkpoints;
        r.loopDemonstrated = ctx.loop.demonstrated;
        r.loopCard = ctx.loop.loopCard;
        r.loopTurn = ctx.loop.loopTurn;
        r.activationCapHit = ctx.loop.capHit;
        r.capCard = ctx.loop.capCard;
        r.openingHand = ctx.openingHand;
        r.openingFingerprint = ctx.openingFingerprint;
        r.steeredPlays = ctx.steeredPlays;
        r.notes = ctx.notes;
        if (failure[0] != null) {
            r.notes.add("game thread failed: " + failure[0]);
        }
        if (keepLog && game != null) {
            List<GameLogEntry> entries = new ArrayList<>(game.getGameLog().getLogEntries(null));
            Collections.reverse(entries);
            String lastCheckpoint = "--- checkpoint: end of pilot turn " + ctx.config.lastCheckpoint() + ":";
            int entryIndex = -1;
            for (GameLogEntry e : entries) {
                entryIndex++;
                if (e.type() == GameLogEntryType.PHASE || e.type() == GameLogEntryType.MANA
                        || e.message().startsWith("Match Duration")) { // wall-clock time
                    continue;
                }
                r.log.add(e.type() == GameLogEntryType.INFORMATION ? e.message() : e.type().getCaption() + ": " + e.message());
                if (drawsAtEntry != null) {
                    r.rng.add(entryIndex < drawsAtEntry.size() ? drawsAtEntry.get(entryIndex) : -1L);
                }
                if ((ctx.turnLimitReached && e.message().startsWith("[bench] Turn limit reached"))
                        || (ctx.boardLimitReached && e.message().startsWith(BoardLimit.MARKER))
                        || (ctx.actionLimitReached && e.message().startsWith(BoardLimit.ACTION_MARKER))) {
                    break; // what follows is Forge's tally of the forced ending, not play
                }
                if (!ctx.podMode && ctx.finishedNormally && e.message().startsWith(lastCheckpoint)) {
                    // The benchmark ends the game as a draw here. Forge's end-of-match lines that follow
                    // (outcome, match tally) describe that forced ending, not play, and their tally is not stable.
                    r.log.add("[bench] Stopped after the last checkpoint.");
                    break;
                }
            }
        }
        return r;
    }
}
