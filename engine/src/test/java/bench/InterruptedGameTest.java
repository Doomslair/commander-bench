package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A game cut off in the middle (cancelled, or stopped by the per-game timeout) must leave nothing behind that changes
 * a later game: the same game played before and after the interrupted ones writes the same log. The interrupted games'
 * threads may still be winding down while the later game plays (GameRun waits only five seconds for them).
 */
class InterruptedGameTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    private static TournamentConfig config() throws Exception {
        Path root = Path.of(System.getProperty("bench.root", ".."));
        return Json.read(root.resolve("docs/results/tournament-ghave-v2/config.json"), TournamentConfig.class);
    }

    private static TournamentRunner.GameRecord record(int pod, long seed, List<Integer> seats) {
        TournamentRunner.GameRecord rec = new TournamentRunner.GameRecord();
        rec.stage = "qualification";
        rec.pod = pod;
        rec.game = 0;
        rec.seed = seed;
        rec.seats = new ArrayList<>(seats);
        return rec;
    }

    /** Plays qualification/0/0 of the recorded tournament (a short game) and returns its log's hash. */
    private static String shortGame(TournamentConfig cfg, List<TournamentRunner.Entrant> ents, Path logs) throws Exception {
        TournamentRunner.GameRecord rec = record(0, 1, List.of(4, 7, 11, 13));
        Files.createDirectories(logs);
        TournamentRunner.play(rec, cfg, ents, logs);
        assertEquals("win", rec.end);
        assertNotNull(rec.log);
        return SpeedBench.sha256(logs.resolve(rec.log));
    }

    @Test
    void interruptedGamesDoNotChangeLaterGames(@TempDir Path tmp) throws Exception {
        TournamentConfig cfg = config();
        cfg.keepLogs = true;
        List<TournamentRunner.Entrant> ents = TournamentRunner.loadEntrants(cfg);
        String before = shortGame(cfg, ents, tmp.resolve("before"));

        // a long game cancelled after three seconds, on another thread
        TournamentConfig cancelCfg = config();
        cancelCfg.keepLogs = true;
        cancelCfg.cancel = new Cancel();
        TournamentRunner.GameRecord cancelled = record(172, 173, List.of(3, 10, 12, 11));
        Files.createDirectories(tmp.resolve("cancelled"));
        Files.createDirectories(tmp.resolve("timeout"));
        Thread other = new Thread(() -> {
            try {
                TournamentRunner.play(cancelled, cancelCfg, ents, tmp.resolve("cancelled"));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        other.start();
        // meanwhile, another long game stopped by a three-second timeout
        TournamentConfig timeoutCfg = config();
        timeoutCfg.keepLogs = true;
        timeoutCfg.gameTimeoutSeconds = 3;
        TournamentRunner.GameRecord timedOut = record(153, 154, List.of(0, 6, 12, 15));
        Thread.sleep(3000);
        cancelCfg.cancel.request();
        TournamentRunner.play(timedOut, timeoutCfg, ents, tmp.resolve("timeout"));
        other.join(120_000);
        if (other.isAlive()) {
            fail("the cancelled game's caller did not return within 2 minutes\n" + ThreadDumps.all("cancelled game did not return"));
        }
        assertEquals("cancelled", cancelled.end);
        assertEquals("timeout", timedOut.end);

        assertEquals(before, shortGame(cfg, ents, tmp.resolve("after")), "the same game after interrupted ones");
    }
}
