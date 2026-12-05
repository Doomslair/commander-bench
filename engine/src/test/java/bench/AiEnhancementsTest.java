package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import forge.ai.AiEnhancements;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.Match;
import forge.game.player.RegisteredPlayer;
import forge.util.MyRandom;

/**
 * The games Forge hosts (constructed, Commander, quest, Adventure) get the same AI improvements as the benchmark's
 * default configuration: Forge's AiEnhancements (patch 0054) and the bench's GameRun.applyAiSwitches set the same
 * switches on {@link Game}. A switch added to one and not the other fails here.
 */
class AiEnhancementsTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    private static Game game() throws Exception {
        Path root = Path.of(System.getProperty("bench.root", ".."));
        TournamentConfig cfg = Json.read(root.resolve("bench/tournament-ghave.json"), TournamentConfig.class);
        List<TournamentRunner.Entrant> ents = TournamentRunner.loadEntrants(cfg);
        MyRandom.setRandom(new Random(1));
        TrialContext ctx = new TrialContext(new GoldfishConfig(), null, Integer.MAX_VALUE, 1, null, false, PodConfig.defaultPilot());
        List<RegisteredPlayer> players = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            RegisteredPlayer rp = RegisteredPlayer.forCommander(ents.get(i).deck);
            rp.setPlayer(new BenchLobbyPlayer("P" + (i + 1), BenchLobbyPlayer.Role.FORGE_AI, ctx));
            players.add(rp);
        }
        GameRules rules = new GameRules(GameType.Commander);
        rules.setAppliedVariants(EnumSet.of(GameType.Commander));
        return new Match(rules, players, "switches").createGame();
    }

    /** Every boolean AI switch on Game but the Monte Carlo ones, by name. */
    private static Map<String, Boolean> switches(Game g) throws IllegalAccessException {
        Map<String, Boolean> m = new TreeMap<>();
        for (Field f : Game.class.getFields()) {
            if (f.getType() == boolean.class && f.getName().startsWith("AI_") && !f.getName().startsWith("AI_FLAT_MONTE_CARLO")
                    && !Modifier.isStatic(f.getModifiers())) {
                m.put(f.getName(), f.getBoolean(g));
            }
        }
        return m;
    }

    private static void clear(Game g) throws IllegalAccessException {
        for (String name : switches(g).keySet()) {
            try {
                Game.class.getField(name).setBoolean(g, false);
            } catch (NoSuchFieldException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @Test
    void hostedGamesGetTheBenchDefaults() throws Exception {
        Game g = game();
        clear(g);
        GameRun.applyAiSwitches(g, new GoldfishConfig());
        Map<String, Boolean> bench = switches(g);
        clear(g);
        AiEnhancements.apply(g, true);
        assertEquals(bench, switches(g));
        assertTrue(bench.values().stream().filter(b -> b).count() >= 23, "the improvements are on: " + bench);
        assertFalse(bench.get("AI_SURE_PLAYS"));
        assertFalse(bench.get("AI_COMBO_ASSEMBLY"));

        AiEnhancements.apply(g, false);
        assertTrue(switches(g).values().stream().noneMatch(b -> b), "the preference switched off leaves stock Forge: " + switches(g));
    }

    @Test
    void oneCanBeSwitchedOffAlone() throws Exception {
        Game g = game();
        String old = System.getProperty("forge.ai.enhancementsOff");
        System.setProperty("forge.ai.enhancementsOff", "sequencing, lifeX");
        try {
            AiEnhancements.apply(g, true);
        } finally {
            if (old == null) {
                System.clearProperty("forge.ai.enhancementsOff");
            } else {
                System.setProperty("forge.ai.enhancementsOff", old);
            }
        }
        assertFalse(g.AI_SEQUENCING);
        assertFalse(g.AI_LIFE_X);
        assertTrue(g.AI_COST_BENEFITS);
        assertTrue(g.AI_DAMAGE_ANY_OPPONENT);
    }
}
