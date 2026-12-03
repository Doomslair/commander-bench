package bench;

import java.util.*;

import forge.game.Game;
import forge.game.GameLogEntry;
import forge.game.GameLogEntryType;
import forge.game.card.Card;
import forge.game.event.*;
import forge.game.phase.PhaseHandler;
import forge.game.player.Player;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.zone.ZoneType;

/**
 * Lets a person watch a game: board snapshots taken on the game's own thread (read-only, so the game is unchanged),
 * plus optional pacing and pausing for replays. A viewer polls {@link #latest()}.
 *
 * <p>Live tournament games are only sampled (a few snapshots a second, while someone watches), never slowed: a
 * paused live game would run into its time limit. Replays of recorded games can be slowed and paused freely.
 */
public final class GameWatch {
    /** A group of identical permanents. */
    public static final class CardLine {
        public String name;
        public int count = 1;
        public boolean tapped;
        public boolean token;
        public boolean creature;
        public boolean commander;
        public boolean attacking;
        public int power;
        public int toughness;
        public String counters = "";

        String key() {
            return name + '|' + tapped + '|' + token + '|' + creature + '|' + commander + '|' + attacking + '|' + power + '/' + toughness + '|' + counters;
        }
    }

    public static final class Seat {
        public String deck;
        public List<String> commanders = new ArrayList<>();
        public int life;
        public int poison;
        public int maxCommanderDamage;
        public int hand;
        public List<String> handCards = new ArrayList<>();
        public int library;
        public int graveyard;
        public int exile;
        public int lands;
        public int landsTapped;
        public List<CardLine> creatures = new ArrayList<>();
        public List<CardLine> others = new ArrayList<>();
        public List<String> commandZone = new ArrayList<>();
        public boolean active;
        public boolean priority;
        public boolean lost;
        public boolean monarch;
        /** Final place once the game is scored, else 0. */
        public double place;
    }

    public static final class Snapshot {
        public long seq;
        public int turn;
        /** Round = each player has had a turn. */
        public int round;
        public String phase = "";
        public String activeDeck = "";
        public List<Seat> seats = new ArrayList<>();
        public List<String> stack = new ArrayList<>();
        public boolean over;
        public String result;
    }

    /** Life totals at the start of each game turn, per seat. */
    public static final class LifePoint {
        public final int turn;
        public final int[] life;

        LifePoint(int turn, int[] life) {
            this.turn = turn;
            this.life = life;
        }
    }

    public final String title;
    public final long startedAt = System.nanoTime();
    public final List<String> seatDecks;
    /** Speed for replays: pause after each visible step, 0 = full speed. */
    public volatile int delayMs;
    public volatile boolean paused;
    /** Viewers showing this game; without one nothing is captured. */
    private final java.util.concurrent.atomic.AtomicInteger viewers = new java.util.concurrent.atomic.AtomicInteger();
    /** Replays only: pacing and pausing are honoured. */
    final boolean replay;

    private volatile Snapshot latest;
    private final List<LifePoint> lives = Collections.synchronizedList(new ArrayList<>());
    private final ArrayDeque<String> log = new ArrayDeque<>();
    private int logSeen;
    private long seq;
    private long lastCapture;
    private Thread gameThread;
    private volatile boolean released;

    public GameWatch(String title, List<String> seatDecks, boolean replay) {
        this.title = title;
        this.seatDecks = List.copyOf(seatDecks);
        this.replay = replay;
    }

    public void addViewer() {
        viewers.incrementAndGet();
    }

    public void removeViewer() {
        viewers.decrementAndGet();
    }

    public Snapshot latest() {
        return latest;
    }

    public List<LifePoint> lifeHistory() {
        synchronized (lives) {
            return new ArrayList<>(lives);
        }
    }

    /** The most recent log lines, oldest first. */
    public List<String> recentLog() {
        synchronized (log) {
            return new ArrayList<>(log);
        }
    }

    /** Stops pacing for good (the viewer closed): the game finishes at full speed. */
    public void release() {
        released = true;
        paused = false;
        delayMs = 0;
    }

    // ---------------------------------------------------------------- game thread

    void onEvent(Game game, GameEvent ev) {
        if (game == null) {
            return;
        }
        if (gameThread == null) {
            gameThread = Thread.currentThread();
        }
        if (ev instanceof GameEventTurnBegan) {
            lives.add(new LifePoint(game.getPhaseHandler().getTurn(), lifeTotals(game)));
        }
        if (!replay && viewers.get() <= 0) {
            return;
        }
        boolean step = isStep(ev);
        long now = System.currentTimeMillis();
        boolean pacing = replay && !released && (delayMs > 0 || paused);
        if (pacing ? step : now - lastCapture >= 150 || ev instanceof GameEventTurnBegan) {
            capture(game);
            lastCapture = now;
        }
        // sleep only on the game's own thread, between actions, never inside a timed AI decision
        if (pacing && step && Thread.currentThread() == gameThread) {
            pace();
        }
    }

    /** Events that separate visible steps of play. They fire on the game thread after a decision is made. */
    private static boolean isStep(GameEvent ev) {
        return ev instanceof GameEventSpellResolved || ev instanceof GameEventSpellAbilityCast || ev instanceof GameEventLandPlayed
                || ev instanceof GameEventAttackersDeclared || ev instanceof GameEventBlockersDeclared || ev instanceof GameEventCombatEnded
                || ev instanceof GameEventTurnBegan;
    }

    private void pace() {
        long until = System.currentTimeMillis() + delayMs;
        try {
            while (!released && (paused || System.currentTimeMillis() < until)) {
                Thread.sleep(paused ? 50 : Math.max(1, Math.min(50, until - System.currentTimeMillis())));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Called once the game is over (any thread: the game no longer changes). */
    void finish(Game game, TournamentRunner.GameRecord rec, List<TournamentRunner.Entrant> ents) {
        if (game == null) {
            return;
        }
        lives.add(new LifePoint(game.getPhaseHandler().getTurn() + 1, lifeTotals(game)));
        capture(game);
        Snapshot s = latest;
        s.over = true;
        if (rec.end == null || rec.end.equals("cancelled")) {
            s.result = "Stopped";
        } else if (rec.winner != null) {
            s.result = ents.get(rec.winner).name + " wins";
        } else {
            s.result = "No winner (" + rec.end + ")";
        }
        if (rec.placement != null) {
            for (int i = 0; i < s.seats.size() && i < rec.placement.length; i++) {
                s.seats.get(i).place = rec.placement[i];
            }
        }
        latest = s;
    }

    private int[] lifeTotals(Game game) {
        List<Player> ps = seatOrder(game);
        int[] l = new int[seatDecks.size()];
        for (int i = 0; i < l.length; i++) {
            Player p = i < ps.size() ? ps.get(i) : null;
            l[i] = p == null ? 0 : p.hasLost() ? Math.min(0, p.getLife()) : p.getLife();
        }
        return l;
    }

    /** Players in seat order (by deck name; registered order as a fallback). */
    private List<Player> seatOrder(Game game) {
        List<Player> reg = new ArrayList<>(game.getRegisteredPlayers());
        List<Player> out = new ArrayList<>();
        for (String d : seatDecks) {
            Player m = null;
            for (Player p : reg) {
                if (p.getName().equals(d)) {
                    m = p;
                    break;
                }
            }
            out.add(m);
        }
        for (int i = 0; i < out.size(); i++) {
            if (out.get(i) == null && i < reg.size()) {
                out.set(i, reg.get(i));
            }
        }
        return out;
    }

    private void capture(Game game) {
        Snapshot s = new Snapshot();
        s.seq = ++seq;
        PhaseHandler ph = game.getPhaseHandler();
        s.turn = ph.getTurn();
        int n = Math.max(1, seatDecks.size());
        s.round = (s.turn + n - 1) / n;
        s.phase = ph.getPhase() == null ? "" : ph.getPhase().nameForUi;
        Player active = ph.getPlayerTurn();
        Player prio = ph.getPriorityPlayer();
        s.activeDeck = active == null ? "" : active.getName();
        List<Player> ps = seatOrder(game);
        for (int i = 0; i < seatDecks.size(); i++) {
            Player p = ps.get(i);
            Seat seat = new Seat();
            seat.deck = seatDecks.get(i);
            if (p != null) {
                fill(seat, p, game);
                seat.active = p == active;
                seat.priority = p == prio;
            }
            s.seats.add(seat);
        }
        for (SpellAbilityStackInstance si : game.getStack()) {
            if (s.stack.size() >= 8) {
                s.stack.add("…");
                break;
            }
            Player who = si.getActivatingPlayer();
            s.stack.add((who == null ? "" : who.getName() + ": ") + cut(si.getStackDescription(), 160));
        }
        List<GameLogEntry> all = game.getGameLog().getAllEntries();
        synchronized (log) {
            for (int i = Math.min(logSeen, all.size()); i < all.size(); i++) {
                GameLogEntry e = all.get(i);
                if (e.type() == GameLogEntryType.MANA || e.type() == GameLogEntryType.PHASE || e.message() == null) {
                    continue;
                }
                log.addLast(cut(e.message(), 200));
                while (log.size() > 200) {
                    log.removeFirst();
                }
            }
            logSeen = all.size();
        }
        latest = s;
    }

    private static void fill(Seat seat, Player p, Game game) {
        seat.life = p.getLife();
        seat.poison = p.getPoisonCounters();
        seat.lost = p.hasLost();
        seat.monarch = p.isMonarch();
        for (Card c : p.getCommanders()) {
            seat.commanders.add(c.getName());
        }
        for (Player o : game.getRegisteredPlayers()) {
            if (o == p) {
                continue;
            }
            for (Card c : o.getCommanders()) {
                seat.maxCommanderDamage = Math.max(seat.maxCommanderDamage, p.getCommanderDamage(c));
            }
        }
        for (Card c : p.getCardsIn(ZoneType.Hand)) {
            seat.handCards.add(c.getName());
        }
        seat.hand = seat.handCards.size();
        seat.library = p.getCardsIn(ZoneType.Library).size();
        seat.graveyard = p.getCardsIn(ZoneType.Graveyard).size();
        seat.exile = p.getCardsIn(ZoneType.Exile).size();
        for (Card c : p.getCardsIn(ZoneType.Command)) {
            if (c.isCommander()) {
                seat.commandZone.add(c.getName());
            }
        }
        Map<String, CardLine> creatures = new LinkedHashMap<>();
        Map<String, CardLine> others = new LinkedHashMap<>();
        var combat = game.getCombat();
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
            if (c.isLand() && !c.isCreature()) {
                seat.lands++;
                if (c.isTapped()) {
                    seat.landsTapped++;
                }
                continue;
            }
            CardLine l = new CardLine();
            l.name = c.isFaceDown() ? "Face-down card" : c.getName();
            l.tapped = c.isTapped();
            l.token = c.isToken();
            l.creature = c.isCreature();
            l.commander = c.isCommander();
            l.attacking = combat != null && combat.isAttacking(c);
            if (l.creature) {
                l.power = c.getNetPower();
                l.toughness = c.getNetToughness();
            }
            StringBuilder cs = new StringBuilder();
            for (var e : c.getCounters().entrySet()) {
                if (e.getCount() > 0) {
                    cs.append(cs.length() == 0 ? "" : ", ").append(e.getCount()).append(' ').append(e.getElement().getName());
                }
            }
            l.counters = cs.toString();
            Map<String, CardLine> into = l.creature ? creatures : others;
            CardLine prev = into.get(l.key());
            if (prev != null) {
                prev.count++;
            } else {
                into.put(l.key(), l);
            }
        }
        seat.creatures.addAll(creatures.values());
        seat.others.addAll(others.values());
    }

    private static String cut(String s, int n) {
        if (s == null) {
            return "";
        }
        s = s.replace('\n', ' ');
        return s.length() <= n ? s : s.substring(0, n - 1) + "…";
    }
}
