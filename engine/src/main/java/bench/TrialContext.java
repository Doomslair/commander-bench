package bench;

import java.util.*;

import forge.game.Game;
import forge.game.GameLogEntryType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/** Everything one benchmark game needs to know about itself. Lives on the real game only, never on copies. */
public final class TrialContext {
    public final GoldfishConfig config;
    /** Null in pod games without steering. */
    public final Objective objective;
    /** Pilot turn from which steering is active. */
    public final int switchTurn;
    public final long seed;
    /** Library order (top first) to impose on the pilot; null = Forge's seeded shuffle. */
    public final List<String> libraryOrder;
    public final boolean placeDummies;
    public final PilotPolicy policy;

    public final MetricsTracker tracker;
    public final LoopGuard loop;
    public final List<String> notes = new ArrayList<>();
    /** Wall-clock nanoseconds of each AI decision by kind ("declare attackers", ...), see SeatedAiController. */
    public final java.util.Map<String, List<Long>> decisionNanos = new java.util.concurrent.ConcurrentHashMap<>();

    void noteDecision(final String kind, final long nanos) {
        decisionNanos.computeIfAbsent(kind, k -> java.util.Collections.synchronizedList(new ArrayList<>())).add(nanos);
    }

    /** Per player: decisions timed and their summed nanoseconds (all kinds), for match summaries. */
    final java.util.Map<String, long[]> playerDecisionNanos = new java.util.concurrent.ConcurrentHashMap<>();

    void noteDecision(final String kind, final long nanos, final Player player) {
        noteDecision(kind, nanos);
        if (player != null) {
            final long[] a = playerDecisionNanos.computeIfAbsent(player.getName(), k -> new long[2]);
            synchronized (a) {
                a[0]++;
                a[1] += nanos;
            }
        }
    }

    Game game;
    Player pilot;
    /** Precon pod game: real opponents, no steering, no goldfish tracker. */
    boolean podMode;
    PodRunner.PodTracker podTracker;
    Player startingPlayer;
    /** Index into game.getPlayers() of the starting player; -1 = the pilot starts. */
    int startingSeat = -1;
    boolean setupDone;
    boolean finishedNormally;
    /** Tournament game: every seat is Forge's AI, no pilot; this is bound to the game at set-up. */
    java.util.function.Consumer<Game> allAiBinder;
    /** Pod game stopped by the turn limit. */
    /**
     * Set by another thread (a cancel or the per-game timeout) to end the game. The game thread ends it at its next
     * event (GameRun.StopOnRequest): ending a game from another thread can deadlock with the bench's event subscribers.
     */
    volatile boolean stopRequested;
    boolean turnLimitReached;
    /** Game stopped because the battlefield exploded ({@link BoardLimit}). */
    boolean boardLimitReached;
    int boardChecks;
    /** The board and action limits of this game (BoardLimit); zero switches one off. */
    int maxPermanents = BoardLimit.MAX_PERMANENTS;
    int maxActionsPerTurn = BoardLimit.MAX_ACTIONS_PER_TURN;
    /** Game stopped by too many actions in one turn ({@link BoardLimit#checkActions}). */
    boolean actionLimitReached;
    int actionTurn = -1;
    int actionsThisTurn;
    /** Actions this game turn by the card that made them, to tell a loop (one card repeating) from a long turn. */
    java.util.Map<String, Integer> actionSources = new java.util.HashMap<>();
    /** Why the game was stopped by a limit, for the record's note. */
    String limitNote;
    int steeredPlays;
    List<String> openingHand = new ArrayList<>();
    String openingFingerprint = "";
    private int refilledForTurn = -1;

    public TrialContext(GoldfishConfig config, Objective objective, int switchTurn, long seed, List<String> libraryOrder,
                        boolean placeDummies, PilotPolicy policy) {
        this.config = config;
        this.objective = objective;
        this.switchTurn = switchTurn;
        this.seed = seed;
        this.libraryOrder = libraryOrder;
        this.placeDummies = placeDummies;
        this.policy = policy == null ? new PilotPolicy() : policy;
        this.tracker = new MetricsTracker(this);
        this.loop = new LoopGuard(config.loopCap);
    }

    public int pilotTurn() {
        return podTracker != null ? podTracker.pilotTurns : tracker.pilotTurn();
    }

    public boolean steering() {
        return objective != null && pilotTurn() >= switchTurn;
    }

    public void log(String msg) {
        if (game != null) {
            game.getGameLog().add(GameLogEntryType.INFORMATION, msg);
        }
    }

    public void note(String msg) {
        if (notes.size() < 50) {
            notes.add(msg);
        }
    }

    /** At the pilot's first priority of each of its turns: top up the interaction fixture. */
    void onPilotPriority() {
        int t = pilotTurn();
        if (placeDummies && config.dummies.refill && t > 1 && t != refilledForTurn) {
            refilledForTurn = t;
            int added = TrialSetup.refillDummies(this);
            if (added > 0) {
                log("[fixture] Refilled " + added + " inert target(s) on opponents' side (interaction run fixture).");
            }
        } else if (t != refilledForTurn) {
            refilledForTurn = t;
        }
    }

    void captureOpening() {
        if (pilot == null || !openingHand.isEmpty()) {
            return;
        }
        for (Card c : pilot.getCardsIn(ZoneType.Hand)) {
            openingHand.add(c.getName());
        }
        StringBuilder sb = new StringBuilder();
        for (String n : openingHand) {
            sb.append(n).append(';');
        }
        sb.append("||");
        for (Card c : pilot.getCardsIn(ZoneType.Library)) {
            sb.append(c.getName()).append(';');
        }
        openingFingerprint = Integer.toHexString(sb.toString().hashCode()) + "-" + pilot.getCardsIn(ZoneType.Library).size();
    }
}
