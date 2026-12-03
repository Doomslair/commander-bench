package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Tests that need no rules engine: statistics, library alignment, comparison. */
class PureLogicTest {

    @Test
    void percentilesUseLinearInterpolation() {
        Stats s = Stats.of(new double[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10});
        assertEquals(10, s.n);
        assertEquals(5.5, s.median, 1e-9);
        assertEquals(1.9, s.p10, 1e-9);
        assertEquals(9.1, s.p90, 1e-9);
        assertEquals(1, s.min, 1e-9);
        assertEquals(10, s.max, 1e-9);
        assertEquals(50.0, Stats.pctAtLeast(List.of(1.0, 2.0, 3.0, 4.0), 3), 1e-9);
        Stats one = Stats.of(new double[] {7});
        assertEquals(7, one.p10, 1e-9);
        assertEquals(7, one.p90, 1e-9);
    }

    @Test
    void libraryOrderIsSeededAndDeterministic() {
        List<String> deck = cards("Card", 99);
        List<String> a = GoldfishRunner.libraryOrder(deck, null, 7, false);
        List<String> b = GoldfishRunner.libraryOrder(new ArrayList<>(deck), null, 7, false);
        List<String> c = GoldfishRunner.libraryOrder(deck, null, 8, false);
        assertEquals(a, b, "same seed, same order");
        assertNotEquals(a, c, "different seed, different order");
        assertEquals(new HashSet<>(deck), new HashSet<>(a), "a permutation of the deck");
        assertEquals(deck, GoldfishRunner.libraryOrder(deck, null, 7, true), "fixed order is the list as given");
    }

    @Test
    void revisionKeepsSharedCardsInTheSameLibraryPositions() {
        List<String> base = cards("Card", 99);
        List<String> rev = new ArrayList<>(base);
        rev.set(rev.indexOf("Card 10"), "New A");
        rev.set(rev.indexOf("Card 50"), "New B");
        for (long seed = 1; seed <= 20; seed++) {
            List<String> a = GoldfishRunner.libraryOrder(base, null, seed, false);
            List<String> b = GoldfishRunner.libraryOrder(rev, base, seed, false);
            assertEquals(a.size(), b.size());
            int differing = 0;
            for (int i = 0; i < a.size(); i++) {
                if (!a.get(i).equals(b.get(i))) {
                    differing++;
                    assertTrue(a.get(i).equals("Card 10") || a.get(i).equals("Card 50"), "only swapped cards move");
                    assertTrue(b.get(i).startsWith("New "));
                }
            }
            assertEquals(2, differing, "exactly the two swapped slots differ for seed " + seed);
        }
    }

    @Test
    void compareUsesMatchedSeeds() {
        GoldfishRunner.RunResult a = fakeRun("A", new double[] {1, 2, 3}, new long[] {1, 2, 3});
        GoldfishRunner.RunResult b = fakeRun("B", new double[] {2, 2, 5}, new long[] {1, 2, 3});
        b.alignedTo = "A";
        Report.Comparison c = Report.compare(a, b);
        Report.CompareRow row = c.rows.stream()
                .filter(r -> r.metric.equals("damage.total") && r.checkpoint == 3).findFirst().orElseThrow();
        assertEquals(3, row.pairs);
        assertEquals(1, row.medianDiff, 1e-9, "per-seed differences 1, 0, 2");
        assertEquals(1, row.meanDiff, 1e-9);
        assertEquals(100.0 * 2 / 3, row.pctBBetter, 1e-6);
        assertEquals(0, row.pctBWorse, 1e-9);
        assertTrue(c.seedsMatched);

        GoldfishRunner.RunResult d = fakeRun("D", new double[] {9, 9}, new long[] {5, 6});
        assertTrue(Report.compare(a, d).warnings.stream().anyMatch(w -> w.toLowerCase().contains("seed")),
                "unmatched seeds are flagged");
    }

    private static List<String> cards(String prefix, int n) {
        List<String> l = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            l.add(prefix + " " + i);
        }
        return l;
    }

    private static GoldfishRunner.RunResult fakeRun(String id, double[] damageAtT3, long[] seeds) {
        GoldfishRunner.RunResult r = new GoldfishRunner.RunResult();
        r.id = id;
        r.status = "done";
        r.config = new GoldfishConfig();
        r.config.checkpoints = List.of(3);
        r.config.objectives = List.of("damage");
        r.deck = new GoldfishRunner.DeckInfo();
        r.deck.name = id;
        for (int i = 0; i < seeds.length; i++) {
            GoldfishRunner.Trial t = new GoldfishRunner.Trial();
            t.seed = seeds[i];
            GoldfishRunner.ObjectiveTrial ot = new GoldfishRunner.ObjectiveTrial();
            GoldfishRunner.Cell cell = new GoldfishRunner.Cell();
            cell.switchTurn = 1;
            cell.metrics = new java.util.HashMap<>();
            cell.metrics.put("damage.total", damageAtT3[i]);
            ot.best.put(3, cell);
            t.objectives.put("damage", ot);
            r.trials.add(t);
        }
        return r;
    }

    @Test
    void speedBenchPercentilesAndExactness() {
        double[] v = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
        assertEquals(5, SpeedBench.percentile(v, 50), 1e-9);  // nearest rank
        assertEquals(9, SpeedBench.percentile(v, 90), 1e-9);
        assertEquals(10, SpeedBench.percentile(v, 99), 1e-9);
        assertEquals(1, SpeedBench.percentile(v, 1), 1e-9);

        SpeedBench.Result base = new SpeedBench.Result();
        SpeedBench.Result run = new SpeedBench.Result();
        base.games.add(speedGame("q/1/0", 10, "win", 40, "aa"));
        base.games.add(speedGame("q/2/0", 20, "win", 50, "bb"));
        run.games.add(speedGame("q/1/0", 5, "win", 40, "aa"));
        run.games.add(speedGame("q/2/0", 10, "win", 50, "bb"));
        String exact = SpeedBench.report(run, base);
        assertTrue(exact.contains("identical game logs: 2 of 2 (exact"), exact);
        assertTrue(exact.contains("30.0 s -> 15.0 s (-50.0%)"), exact);

        run.games.set(1, speedGame("q/2/0", 10, "win", 51, "cc"));
        String changed = SpeedBench.report(run, base);
        assertTrue(changed.contains("identical game logs: 1 of 2 (NOT exact"), changed);
        assertTrue(changed.contains("differs: q/2/0"), changed);
        // a game that ended differently is left out of the time comparison
        assertTrue(changed.contains("10.0 s -> 5.0 s"), changed);
    }

    @Test
    void gameQueueTakesThePredictedLongestGameOnceTimesAreKnown() {
        List<TournamentRunner.GameRecord> games = new ArrayList<>();
        games.add(record(0, 1, 2, 3));
        games.add(record(4, 5, 6, 7));
        games.add(record(0, 4, 8, 9));
        games.add(record(1, 5, 2, 6));
        GameQueue q = new GameQueue(games);
        // nothing finished yet: schedule order
        TournamentRunner.GameRecord first = q.next();
        assertEquals(games.get(0), first);
        TournamentRunner.GameRecord second = q.next();
        assertEquals(games.get(1), second);
        first.millis = 100_000; // decks 0-3: slow
        q.finished(first);
        second.millis = 10_000; // decks 4-7: fast
        q.finished(second);
        // game 3 (seats 1, 2 slow; 5, 6 fast) = 220 s; game 2 (seat 0 slow, 4 fast, 8 and 9 unseen at the mean of 55) = 220 s:
        // a tie keeps schedule order
        assertEquals(games.get(2), q.next());
        assertEquals(games.get(3), q.next());
        assertEquals(null, q.next());

        GameQueue q2 = new GameQueue(List.of(record(4, 5, 6, 7), record(0, 1, 4, 5), record(0, 1, 2, 3)));
        TournamentRunner.GameRecord slow = record(0, 1, 2, 3);
        slow.millis = 50_000;
        q2.finished(slow);
        TournamentRunner.GameRecord fast = record(8, 9, 10, 11);
        fast.millis = 10_000;
        q2.finished(fast);
        // predictions: (4, 5, 6, 7) all unseen at the mean of 30 = 120 s; (0, 1, 4, 5) = 50 + 50 + 30 + 30 = 160 s; (0, 1, 2, 3) = 200 s
        assertEquals(List.of(0, 1, 2, 3), q2.next().seats);
        assertEquals(List.of(0, 1, 4, 5), q2.next().seats);
        q2.abandon();
        assertEquals(null, q2.next());
    }

    private static TournamentRunner.GameRecord record(int... seats) {
        TournamentRunner.GameRecord g = new TournamentRunner.GameRecord();
        for (int s : seats) {
            g.seats.add(s);
        }
        return g;
    }

    private static SpeedBench.GameResult speedGame(String key, double seconds, String end, int turns, String sha) {
        SpeedBench.GameResult g = new SpeedBench.GameResult();
        g.key = key;
        g.label = "x";
        g.seconds = seconds;
        g.end = end;
        g.gameTurns = turns;
        g.logSha256 = sha;
        return g;
    }
}
