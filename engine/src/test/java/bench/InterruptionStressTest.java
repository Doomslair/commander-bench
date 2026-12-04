package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Repeated cancellation and timeouts (-Dbench.stress=ROUNDS, off by default): each round starts three long games at
 * once, ends them after a random 0.2–4 s (two cancelled, one by its timeout, at different moments), then plays a
 * reference game. Every round must end every game, return every caller within the limits, leave no game thread
 * running, and play the reference game exactly as before the first round.
 */
@EnabledIfSystemProperty(named = "bench.stress", matches = "\\d+")
class InterruptionStressTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    private static TournamentConfig config() throws Exception {
        Path root = Path.of(System.getProperty("bench.root", ".."));
        TournamentConfig cfg = Json.read(root.resolve("docs/results/tournament-ghave-v2/config.json"), TournamentConfig.class);
        cfg.keepLogs = true;
        return cfg;
    }

    private static TournamentRunner.GameRecord record(int pod, long seed, List<Integer> seats) {
        TournamentRunner.GameRecord rec = new TournamentRunner.GameRecord();
        rec.stage = "qualification";
        rec.pod = pod;
        rec.seed = seed;
        rec.seats = new ArrayList<>(seats);
        return rec;
    }

    private static String reference(TournamentConfig cfg, List<TournamentRunner.Entrant> ents, Path logs) throws Exception {
        TournamentRunner.GameRecord rec = record(0, 1, List.of(4, 7, 11, 13));
        Files.createDirectories(logs);
        TournamentRunner.play(rec, cfg, ents, logs);
        assertEquals("win", rec.end);
        return SpeedBench.sha256(logs.resolve(rec.log));
    }

    private static long benchGameThreads() {
        return Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().startsWith("bench-game-") && t.isAlive()).count();
    }

    @Test
    void repeatedInterruptionsLeaveNothingBehind(@TempDir Path tmp) throws Exception {
        int rounds = Integer.getInteger("bench.stress");
        TournamentConfig cfg = config();
        List<TournamentRunner.Entrant> ents = TournamentRunner.loadEntrants(cfg);
        String expected = reference(cfg, ents, tmp.resolve("ref0"));
        Random rnd = new Random(Long.getLong("bench.stress.seed", 1));
        long[][] games = {{172, 173, 3, 10, 12, 11}, {153, 154, 0, 6, 12, 15}, {110, 111, 2, 7, 6, 0}};
        for (int round = 1; round <= rounds; round++) {
            List<Thread> callers = new ArrayList<>();
            List<TournamentRunner.GameRecord> recs = new ArrayList<>();
            List<Cancel> cancels = new ArrayList<>();
            for (int i = 0; i < games.length; i++) {
                long[] g = games[i];
                TournamentConfig c = config();
                if (i == 2) {
                    c.gameTimeoutSeconds = 1 + rnd.nextInt(4); // ended by its timeout
                } else {
                    c.cancel = new Cancel();
                    cancels.add(c.cancel);
                }
                TournamentRunner.GameRecord rec = record((int) g[0], g[1], List.of((int) g[2], (int) g[3], (int) g[4], (int) g[5]));
                recs.add(rec);
                Path dir = tmp.resolve("r" + round + "g" + i);
                Files.createDirectories(dir);
                Thread t = new Thread(() -> {
                    try {
                        TournamentRunner.play(rec, c, ents, dir);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }, "stress-caller-" + round + "-" + i);
                callers.add(t);
                t.start();
            }
            for (Cancel c : cancels) {
                Thread.sleep(200 + rnd.nextInt(2000));
                c.request();
            }
            for (Thread t : callers) {
                t.join(60_000);
                if (t.isAlive()) {
                    fail("round " + round + ": " + t.getName() + " did not return\n" + ThreadDumps.all("stress round " + round));
                }
            }
            assertEquals("cancelled", recs.get(0).end, "round " + round);
            assertEquals("cancelled", recs.get(1).end, "round " + round);
            assertTrue(recs.get(2).end.equals("timeout") || recs.get(2).end.equals("win"), "round " + round + ": " + recs.get(2).end);
            long deadline = System.currentTimeMillis() + 10_000;
            while (benchGameThreads() > 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(100);
            }
            assertEquals(0, benchGameThreads(), "round " + round + ": game threads still running\n" + ThreadDumps.all("leftover game threads"));
            assertEquals(expected, reference(cfg, ents, tmp.resolve("ref" + round)), "round " + round + ": the reference game changed");
            System.out.println("[stress] round " + round + " of " + rounds + " ok");
        }
    }
}
