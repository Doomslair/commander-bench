package bench;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import forge.ai.simulation.FlatMonteCarloPicker;
import forge.ai.simulation.FlatMonteCarloStats;

/**
 * Monte Carlo with a counted budget (patch 0055, {@code aiSearchRollouts}): a game replays exactly from its seed, and
 * the rollouts stay within the budget, which they did not while the per-player switch also reached the rollouts' own
 * copies of the game (Monte Carlo searching inside its rollouts).
 */
class CountedSearchTest {
    private static final int ROLLOUTS = 6;

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    private static TournamentConfig mirror(boolean selective) {
        TournamentConfig cfg = new TournamentConfig();
        String precon = "Abzan Armor [TDC] [2025]";
        TournamentConfig.Entry on = TournamentConfig.Entry.precon(precon);
        on.name = "MC on";
        on.aiSearch = true;
        TournamentConfig.Entry off = TournamentConfig.Entry.precon(precon);
        off.name = "MC off";
        off.aiSearch = false;
        cfg.entrants.add(on);
        cfg.entrants.add(off);
        cfg.maxRounds = 3;
        cfg.keepLogs = true;
        cfg.gameTimeoutSeconds = 240;
        cfg.aiSearchRollouts = ROLLOUTS;
        cfg.aiSearchSelective = selective;
        return cfg;
    }

    private static String log(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            Path gz = files.filter(p -> p.getFileName().toString().endsWith(".txt.gz")).findFirst().orElseThrow();
            try (InputStream in = new GZIPInputStream(Files.newInputStream(gz))) {
                return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
        }
    }

    private record Run(TournamentRunner.GameRecord rec, String log, int rollouts, long decisions, long[] quiet) {
    }

    private static Run play(TournamentConfig cfg, Path out) throws Exception {
        FlatMonteCarloStats.reset();
        int before = FlatMonteCarloPicker.getTotalRollouts();
        TournamentRunner.GameRecord rec = TournamentRunner.quickMatch(cfg, out, null);
        return new Run(rec, log(out), FlatMonteCarloPicker.getTotalRollouts() - before, FlatMonteCarloStats.getDecisions(),
                FlatMonteCarloStats.getEscalation("quiet"));
    }

    @Test
    void countedBudgetReplaysExactly(@TempDir Path tmp) throws Exception {
        Run a = play(mirror(false), tmp.resolve("a"));
        Run b = play(mirror(false), tmp.resolve("b"));
        assertArrayEquals(new boolean[] {true, false}, a.rec.monteCarlo);
        assertTrue(a.rollouts > 0, "Monte Carlo played rollouts");
        assertEquals(a.log, b.log, "the same seed gives the same game");
        assertEquals(a.rollouts, b.rollouts);
        assertEquals(a.decisions, b.decisions);
        // Every game turn has a budget of four decisions' worth; a win is confirmed with a few rollouts more. Monte Carlo
        // inside its own rollouts (the copies' players carrying the per-player switch) used hundreds per turn.
        assertTrue(a.rollouts <= a.rec.gameTurns * (4 * ROLLOUTS + 8), a.rollouts + " rollouts in " + a.rec.gameTurns + " turns");
    }

    @Test
    void selectiveKeepsTheHeuristicsOnQuietDecisions(@TempDir Path tmp) throws Exception {
        Run all = play(mirror(false), tmp.resolve("all"));
        Run sel = play(mirror(true), tmp.resolve("sel"));
        // Quiet decisions: rolled out without the switch, kept with it (no rollouts, never changed).
        assertEquals(0, sel.quiet[1], "no quiet decision is decided by rollouts");
        assertEquals(0, sel.quiet[3]);
        assertTrue(sel.rollouts <= all.rollouts, sel.rollouts + " > " + all.rollouts);
    }

    @Test
    void oneRolloutIsNoBudget() {
        TournamentConfig cfg = mirror(false);
        cfg.aiSearchRollouts = 1;
        assertThrows(IllegalArgumentException.class, cfg::validateLimits);
    }
}
