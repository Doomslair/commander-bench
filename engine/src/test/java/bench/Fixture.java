package bench;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;

import com.google.common.eventbus.Subscribe;

import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.GameRules;
import forge.game.GameScope;
import forge.game.GameState;
import forge.game.GameType;
import forge.game.Match;
import forge.game.event.GameEvent;
import forge.game.event.GameEventTurnEnded;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.util.MyRandom;

/**
 * A competency fixture: a four-player Commander game set to a board written in Forge's puzzle format
 * ({@link GameState}: {@code p0battlefield=Ghave, Guru of Spores|Counters:P1P1=3;Forest;...}), played by Forge's AI
 * with the bench's tournament settings for a given number of turns. The AI decides everything; the test reads what
 * happened (the game log, the board at the end).
 * <p>
 * Every zone of every player is replaced by the state, so a state that leaves a library empty makes that player lose
 * at their next draw: give each player a library ({@link #LIBRARY}). The decks the players are registered with only
 * matter for the commander rules; the state's {@code |IsCommander} sets a player's commander.
 */
final class Fixture {

    /** Twenty basic lands, a library for players whose draws do not matter. */
    static final String LIBRARY = String.join(";", java.util.Collections.nCopies(20, "Wastes"));

    /** The result of a fixture: the game as it was when it stopped, and its log, oldest line first. */
    record Outcome(Game game, List<String> log) {
        Player player(int seat) {
            return game.getRegisteredPlayers().get(seat);
        }

        /** Log lines matching a regular expression (searched anywhere in the line). */
        List<String> lines(String regex) {
            Pattern p = Pattern.compile(regex);
            return log.stream().filter(l -> p.matcher(l).find()).toList();
        }

        int count(String regex) {
            return lines(regex).size();
        }

        /** Cards named {@code name} that seat controls on the battlefield. */
        long onBattlefield(int seat, String name) {
            return player(seat).getCardsIn(forge.game.zone.ZoneType.Battlefield).stream().filter(c -> c.getName().equals(name)).count();
        }

        String dump() {
            return String.join("\n", log);
        }
    }

    private static final class StopAfterTurns {
        private final Game game;
        private int turnsLeft;

        StopAfterTurns(Game game, int turns) {
            this.game = game;
            this.turnsLeft = turns;
        }

        @Subscribe
        public void onEvent(GameEvent ev) {
            if (ev instanceof GameEventTurnEnded && --turnsLeft <= 0 && !game.isGameOver()) {
                game.setGameOver(GameEndReason.Draw);
            }
        }
    }

    /**
     * {@link GameState#applyToGame} hands the work to one of Forge's own game threads when called from any other
     * thread, where it would run alongside this game's loop. The fixture's game runs on its own thread, so the state
     * is applied there, before the first priority.
     */
    private static final class Board extends GameState {
        void applyHere(Game game) {
            applyGameOnThread(game);
            // A player the state gives no commander keeps the commander effect of its deck, which the state took out
            // of the command zone; a copy of the game (GameCopier) can't find it there. Put a fresh one back.
            for (Player p : game.getPlayers()) {
                if (p.getCommanders().isEmpty()) {
                    p.createCommanderEffect();
                }
            }
            // The AI reads its deck plan (the combos of its list) once, at its first decision, which can come before the
            // state is applied, from the entrant's deck the fixture starts with. Have it read the state's cards instead.
            for (Player p : game.getPlayers()) {
                if (p.getController() instanceof forge.ai.PlayerControllerAi) {
                    try {
                        PLAN.set(((forge.ai.PlayerControllerAi) p.getController()).getAi(), null);
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
        }
    }

    private static final java.lang.reflect.Field PLAN;

    static {
        try {
            PLAN = forge.ai.AiController.class.getDeclaredField("flatMcDeckPlan");
            PLAN.setAccessible(true);
        } catch (NoSuchFieldException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private Fixture() {
    }

    /** The main deck of one of Forge's Commander precons, as a state's library entry ("Card;Card;..."). */
    static String preconLibrary(String precon) throws java.io.IOException {
        final List<String> out = new java.util.ArrayList<>();
        boolean main = false;
        for (String l : java.nio.file.Files.readAllLines(Path.of("res/quest/commanderprecons/" + precon + ".dck"))) {
            if (l.startsWith("[")) {
                main = l.equals("[Main]");
            } else if (main && l.matches("^\\d+ .*")) {
                final String[] p = l.split(" ", 2);
                final String name = p[1].split("\\|")[0];
                for (int i = 0; i < Integer.parseInt(p[0]); i++) {
                    out.add(name);
                }
            }
        }
        return String.join(";", out);
    }

    /**
     * Plays the state for {@code turns} turns (the state's own turn counts as the first) on a game thread, with seed
     * {@code seed}, and returns what happened. Each line of {@code state} is one {@link GameState} entry.
     */
    /** Extra settings of the next games, applied after the ones above (a test sets it and puts it back). */
    static volatile java.util.function.Consumer<Game> setup = g -> {
    };

    static Outcome play(String state, int turns, long seed) throws Exception {
        return play(state, turns, seed, false);
    }

    /** As {@link #play(String, int, long)}, with the AI seats' resource engines ({@link ResourceEngine}) on or off. */
    static Outcome play(String state, int turns, long seed, boolean engines) throws Exception {
        return play(state, turns, seed, engines, false);
    }

    /** As {@link #play(String, int, long, boolean)}, with combo-aware removal targets on or off. */
    static Outcome play(String state, int turns, long seed, boolean engines, boolean comboTargeting) throws Exception {
        return play(state, turns, seed, engines, comboTargeting, false);
    }

    /** The AI settings of a fixture, each off or on: resource engines, combo-aware removal, deterministic combo plays. */
    static Outcome play(String state, int turns, long seed, boolean engines, boolean comboTargeting, boolean surePlays)
            throws Exception {
        return play(state, turns, seed, engines, comboTargeting, surePlays, g -> {
        });
    }

    /** As above, with settings for this game only, applied after {@link #setup} (safe with games played at once). */
    static Outcome play(String state, int turns, long seed, boolean engines, boolean comboTargeting, boolean surePlays,
            java.util.function.Consumer<Game> thisGame) throws Exception {
        final java.util.function.Consumer<Game> shared = setup;
        Path root = Path.of(System.getProperty("bench.root", ".."));
        TournamentConfig cfg = Json.read(root.resolve("bench/tournament-ghave.json"), TournamentConfig.class);
        List<TournamentRunner.Entrant> ents = TournamentRunner.loadEntrants(cfg);
        Game[] game = new Game[1];
        Throwable[] failure = new Throwable[1];
        Thread t = new Thread(() -> {
            GameScope.begin();
            try {
                MyRandom.setRandom(new Random(seed));
                GoldfishConfig gc = new GoldfishConfig();
                gc.loopCap = 60; // as the tournament (TournamentRunner.play)
                gc.aiPlaysFlaggedCards = cfg.aiPlaysFlaggedCards;
                gc.aiEngines = engines;
                gc.aiComboTargeting = comboTargeting;
                gc.aiSurePlays = surePlays;
                TrialContext ctx = new TrialContext(gc, null, Integer.MAX_VALUE, seed, null, false, PodConfig.defaultPilot());
                ctx.podMode = true;
                ctx.startingSeat = 0;
                // the tournament's per-game limits (action limit, loop guard, board limit); the turn limit is ours
                ctx.allAiBinder = new TournamentRunner.Tracker(ctx, 10_000)::bind;
                List<RegisteredPlayer> players = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    RegisteredPlayer rp = RegisteredPlayer.forCommander(ents.get(i).deck);
                    BenchLobbyPlayer lp = new BenchLobbyPlayer("P" + i, BenchLobbyPlayer.Role.FORGE_AI, ctx);
                    lp.setAiProfile("Default");
                    rp.setPlayer(lp);
                    players.add(rp);
                }
                GameRules rules = new GameRules(GameType.Commander);
                rules.setAppliedVariants(EnumSet.of(GameType.Commander));
                Match match = new Match(rules, players, "fixture");
                Game g = match.createGame();
                g.setNoGUIUser();
                // the tournament's settings (GameRun): no wall-clock AI deadline, no time-budgeted search, flagged cards played
                g.AI_TIMEOUT = 100_000;
                g.AI_FLAT_MONTE_CARLO = false;
                g.AI_FLAT_MONTE_CARLO_MAX = false;
                g.AI_PLAY_FLAGGED_CARDS = cfg.aiPlaysFlaggedCards;
                g.AI_COMBO_TARGETING = comboTargeting;
                g.AI_SURE_PLAYS = surePlays;
                g.AI_MULTIPLAYER_WIPES = cfg.aiMultiplayerWipes;
                g.AI_TOKEN_FODDER = cfg.aiTokenFodder;
                g.AI_OPTIONAL_SUBS = cfg.aiOptionalSubs;
                g.AI_LIFE_X = cfg.aiLifeX;
                g.AI_HARMLESS_ETB = cfg.aiHarmlessEtb;
                g.AI_REPEAT_MODES = cfg.aiRepeatModes;
                g.AI_MADNESS_PLAYS = cfg.aiMadnessPlays;
                g.AI_FREE_TRIGGERS = cfg.aiFreeTriggers;
                g.AI_SHARED_DRAW = cfg.aiSharedDraw;
                g.AI_UP_TO_TARGETS = cfg.aiUpToTargets;
                g.AI_ATTACH_CREATED = cfg.aiAttachCreated;
                g.AI_LANDFALL_LANDS = cfg.aiLandfallLands;
                g.AI_OPEN_DEFENDER = cfg.aiOpenDefender;
                g.AI_THRESHOLDS = cfg.aiThresholds;
                g.AI_TAP_ABILITY_VALUE = cfg.aiTapAbilityValue;
                g.AI_TRIGGER_TARGETS = cfg.aiTriggerTargets;
                g.AI_COST_BENEFITS = cfg.aiCostBenefits;
                g.AI_SEQUENCING = cfg.aiSequencing;
                g.AI_ENGINE_COVERAGE = cfg.aiEngineCoverage;
                g.AI_COMBO_PIECES = cfg.aiComboPieces;
                g.AI_DAMAGE_ANY_OPPONENT = cfg.aiDamageAnyOpponent;
                shared.accept(g);
                thisGame.accept(g);
                g.subscribeToEvents(new StopAfterTurns(g, turns));
                game[0] = g;
                Board gs = new Board();
                gs.parse(state.lines().map(String::strip).filter(l -> !l.isEmpty()));
                match.startGame(g, () -> gs.applyHere(g));
            } catch (Throwable e) {
                failure[0] = e;
            } finally {
                GameScope.end();
            }
        }, "fixture-" + seed);
        t.setDaemon(true);
        t.start();
        t.join(300_000);
        if (t.isAlive()) {
            throw new AssertionError("fixture did not finish in 300 s:\n" + ThreadDumps.of(t));
        }
        if (failure[0] != null) {
            throw new Exception(failure[0]);
        }
        List<String> log = new ArrayList<>();
        game[0].getGameLog().getLogEntries(null).forEach(e -> log.add(e.type().getCaption() + ": " + e.message())); // mana abilities included (type MANA)
        java.util.Collections.reverse(log);
        return new Outcome(game[0], log);
    }
}
