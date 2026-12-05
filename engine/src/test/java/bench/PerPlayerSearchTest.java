package bench;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Per-player Monte Carlo (TournamentConfig.Entry.aiSearch) reaches each player's AI controller and follows the entrant,
 * not the seat; Quick Match saves it with its configuration; older configuration files still read. The games are cut
 * to one round, so Monte Carlo's wall-clock budget keeps them short.
 */
class PerPlayerSearchTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    /** A mirror: the same precon twice under two names, Monte Carlo on for the first only (the default is off). */
    private static TournamentConfig mirror() {
        TournamentConfig cfg = new TournamentConfig();
        String precon = "Abzan Armor [TDC] [2025]";
        TournamentConfig.Entry on = TournamentConfig.Entry.precon(precon);
        on.name = "MC on";
        on.aiSearch = true;
        TournamentConfig.Entry follows = TournamentConfig.Entry.precon(precon);
        follows.name = "follows default";
        cfg.entrants.add(on);
        cfg.entrants.add(follows);
        cfg.aiSearch = false;
        cfg.maxRounds = 1;
        cfg.keepLogs = false;
        cfg.gameTimeoutSeconds = 240;
        return cfg;
    }

    @Test
    void settingFollowsTheEntrantThroughSeatRotation() throws Exception {
        TournamentConfig cfg = mirror();
        List<TournamentRunner.Entrant> ents = TournamentRunner.loadEntrants(cfg);
        for (List<Integer> seats : List.of(List.of(0, 1), List.of(1, 0))) {
            TournamentRunner.GameRecord rec = new TournamentRunner.GameRecord();
            rec.stage = "match";
            rec.seed = 7;
            rec.seats = new java.util.ArrayList<>(seats);
            TournamentRunner.play(rec, cfg, ents, null);
            assertNotNull(rec.monteCarlo, "recorded when an entrant has Monte Carlo on");
            boolean[] expected = new boolean[seats.size()];
            for (int s = 0; s < seats.size(); s++) {
                expected[s] = seats.get(s) == 0;
            }
            assertArrayEquals(expected, rec.monteCarlo, "seats " + seats + " (" + rec.end + ")");
        }
    }

    @Test
    void quickMatchSavesTheSettingAndOlderFilesStillRead(@TempDir Path tmp) throws Exception {
        TournamentConfig cfg = mirror();
        cfg.entrants.get(0).aiSearch = false; // both off: fast, and the default (on) is overridden for the first
        cfg.aiSearch = true;
        cfg.entrants.get(1).aiSearch = null;
        cfg.maxPermanents = 0;
        TournamentRunner.GameRecord rec = TournamentRunner.quickMatch(cfg, tmp, null);
        assertArrayEquals(new boolean[] {false, true}, rec.monteCarlo);
        assertTrue(Files.exists(tmp.resolve("game.json")));

        TournamentConfig saved = Json.read(tmp.resolve("config.json"), TournamentConfig.class);
        assertEquals(Boolean.FALSE, saved.entrants.get(0).aiSearch);
        assertNull(saved.entrants.get(1).aiSearch);
        assertTrue(saved.entrants.get(1).usesSearch(saved.aiSearch));
        assertEquals(0, saved.maxPermanents);

        TournamentConfig old = Json.GSON.fromJson("{\"maxRounds\":25,\"entrants\":[{\"name\":\"x\",\"kind\":\"precon\",\"precon\":\"y\"}]}",
                TournamentConfig.class);
        assertNull(old.entrants.get(0).aiSearch);
        assertEquals(BoardLimit.MAX_PERMANENTS, old.maxPermanents);
        assertEquals(BoardLimit.MAX_ACTIONS_PER_TURN, old.maxActionsPerTurn);
        assertEquals(1800, old.gameTimeoutSeconds);
    }

    @Test
    void quickMatchChecksItsEntrantsAndLimits(@TempDir Path tmp) {
        TournamentConfig one = mirror();
        one.entrants.remove(1);
        assertThrows(IllegalArgumentException.class, () -> TournamentRunner.quickMatch(one, tmp, null));
        TournamentConfig same = mirror();
        same.entrants.get(1).name = same.entrants.get(0).name;
        assertThrows(IllegalArgumentException.class, () -> TournamentRunner.quickMatch(same, tmp, null));
        TournamentConfig negative = mirror();
        negative.maxActionsPerTurn = -1;
        assertThrows(IllegalArgumentException.class, () -> TournamentRunner.quickMatch(negative, tmp, null));
    }

    @Test
    void defaultLimitsKeepTheOriginalWording() {
        TournamentConfig cfg = new TournamentConfig();
        assertEquals("Game end: a game with no winner after 25 rounds (100 game turns) stops at the turn limit and is scored as above "
                + "(survivors by life). So does a game whose battlefield passes 1000 permanents (runaway token loops would otherwise "
                + "exhaust memory) and one with more than 500 spells, abilities and land plays in a single turn (a loop). These limits "
                + "count, so where they stop a game does not depend on the machine. ", TournamentRunner.gameEndText(cfg));
        cfg.maxRounds = 0;
        cfg.maxPermanents = 0;
        cfg.maxActionsPerTurn = 0;
        assertTrue(TournamentRunner.gameEndText(cfg).contains("no turn limit"));
        assertTrue(TournamentRunner.gameEndText(cfg).contains("Switched off: the board limit and the action (loop) limit"));
    }
}
