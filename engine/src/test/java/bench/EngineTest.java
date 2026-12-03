package bench;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import forge.deck.Deck;

/**
 * Tests that run real Forge games. Each game is short (to turn 3-5) against passive opponents. The fixture puts
 * named permanents on the pilot's battlefield before turn 1, so the capability under test is measured directly.
 */
class EngineTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    // ------------------------------------------------------------------ deck import

    @Test
    void importReadsCommonFormatsAndReportsUnsupportedCards() {
        String list = String.join("\n",
                "// Commander",
                "1 Kalamax, the Stormsire",
                "// Deck",
                "1x Sol Ring (C21) 263",
                "Arcane Signet [C20]",
                "1 Fire // Ice",
                "1 Lightning Bolt *F*",
                "3 Island",
                "1 Totally Made Up Card",
                "",
                "Sideboard",
                "1 Counterspell");
        DeckImport.Result r = DeckImport.parse(list);
        assertEquals(List.of("Kalamax, the Stormsire"), r.commanders);
        assertTrue(r.main.contains("Sol Ring"));
        assertTrue(r.main.contains("Arcane Signet"));
        assertTrue(r.main.stream().anyMatch(c -> c.startsWith("Fire")), "split card resolved");
        assertTrue(r.main.contains("Lightning Bolt"));
        assertEquals(3, r.main.stream().filter("Island"::equals).count());
        assertEquals(1, r.unsupported.size(), "unknown card is reported, not dropped");
        assertEquals("Totally Made Up Card", r.unsupported.get(0).text());
        assertEquals(9, r.unsupported.get(0).lineNo());
        assertFalse(r.runnable(), "unsupported cards block the run by default");
        assertTrue(r.ignoredLines.stream().anyMatch(i -> i.text().contains("Counterspell")), "sideboard is listed as ignored");
        assertTrue(r.warnings.stream().anyMatch(w -> w.contains("100")), "card-count warning");

        DeckImport.Result marker = DeckImport.parse("1 Kalamax, the Stormsire *CMDR*\n1 Sol Ring");
        assertEquals(List.of("Kalamax, the Stormsire"), marker.commanders);
        DeckImport.Result override = DeckImport.parse("1 Kalamax, the Stormsire\n1 Sol Ring", "Kalamax, the Stormsire");
        assertEquals(List.of("Kalamax, the Stormsire"), override.commanders);
        assertEquals(List.of("Sol Ring"), override.main);
    }

    // ------------------------------------------------------------------ pinger: separate credit per run

    private static Deck mountains() {
        StringBuilder sb = new StringBuilder("Commander\n1 Progenitus\n\nDeck\n99 Mountain\n");
        return DeckImport.toForgeDeck(DeckImport.parse(sb.toString()));
    }

    private static GoldfishConfig fixture(String... permanents) {
        GoldfishConfig cfg = new GoldfishConfig();
        cfg.checkpoints = List.of(1, 3, 5);
        cfg.opponents = 3;
        cfg.mulligan = "keep7";
        cfg.fixedLibraryOrder = true;
        cfg.startingBattlefield = new ArrayList<>(List.of(permanents));
        cfg.keepLogs = true;
        return cfg;
    }

    private static GameRun.Result run(GoldfishConfig cfg, Objective o) {
        Deck d = mountains();
        List<String> order = new ArrayList<>();
        d.getMain().toFlatList().forEach(pc -> order.add(pc.getName()));
        GameRun.Result r = GameRun.goldfish(d, cfg, o, 1, 1, order);
        assertEquals("completed", r.end, "game should reach the last checkpoint: " + r.notes);
        return r;
    }

    private static double at(GameRun.Result r, int cp, String key) {
        Map<String, Double> m = r.checkpoints.get(cp);
        return m.getOrDefault(key, 0.0);
    }

    @Test
    void deathtouchPingerGetsCreditInBothRunsButNeverForOneTapTwice() {
        GoldfishConfig cfg = fixture("Prodigal Sorcerer", "Basilisk Collar->Prodigal Sorcerer");

        GameRun.Result dmg = run(cfg, Objective.DAMAGE);
        assertTrue(at(dmg, 5, "damage.noncombat") >= 4, "damage run: pinger deals direct damage each turn, got "
                + at(dmg, 5, "damage.noncombat"));
        assertEquals(0, at(dmg, 5, "interaction.creaturesRemoved"), "damage run: no creature removal claimed");

        GameRun.Result inter = run(cfg, Objective.INTERACTION);
        assertTrue(at(inter, 5, "interaction.creaturesRemoved") >= 4,
                "interaction run: deathtouch pings kill a creature each turn, got " + at(inter, 5, "interaction.creaturesRemoved"));
        assertEquals(0, at(inter, 5, "damage.noncombat"), "interaction run: the same taps are not also counted as player damage");

        // Each tap is credited once: total pings in a run cannot exceed one per untap.
        assertTrue(at(dmg, 5, "damage.noncombat") <= 5 * 1 + 4, "at most one ping per untap (5 own turns, plus opponents' turns)");
        assertTrue(at(inter, 5, "interaction.creaturesRemoved") <= 9);

        assertFalse(dmg.loopDemonstrated, "a pinger is finite repeatable output, not a loop");
        assertFalse(inter.loopDemonstrated);
        assertFalse(dmg.activationCapHit);
    }

    @Test
    void pingerWithoutDeathtouchRemovesNothingFromTwoToughnessTargets() {
        GameRun.Result inter = run(fixture("Prodigal Sorcerer"), Objective.INTERACTION);
        assertEquals(0, at(inter, 5, "interaction.creaturesRemoved"), "1 damage does not kill a 2/2 dummy");
        GameRun.Result dmg = run(fixture("Prodigal Sorcerer"), Objective.DAMAGE);
        assertTrue(at(dmg, 5, "damage.noncombat") >= 4);
    }

    // ------------------------------------------------------------------ demonstrated unbounded loop

    @Test
    void lifelinkBallistaWithHeliodIsReportedAsDemonstratedLoopAndCapped() {
        GoldfishConfig cfg = fixture("Walking Ballista{P1P1=2}", "Heliod, Sun-Crowned", "Basilisk Collar->Walking Ballista");
        cfg.checkpoints = List.of(1, 3);
        cfg.loopCap = 30;
        GameRun.Result r = run(cfg, Objective.DAMAGE);
        assertTrue(r.loopDemonstrated, "recurring position with growing damage must be flagged: " + r.notes);
        assertEquals("Walking Ballista", r.loopCard);
        assertEquals(1.0, at(r, 1, "loop.demonstrated"));
        double d1 = at(r, 1, "damage.noncombat");
        assertTrue(d1 >= 3, "several iterations happened before the flag, got " + d1);
        assertTrue(d1 <= cfg.loopCap + 2, "output is capped per turn, got " + d1);
    }

    // ------------------------------------------------------------------ determinism

    @Test
    void sameSeedGivesIdenticalResults() {
        String list = new StringBuilder("Commander\n1 Kalamax, the Stormsire\n\nDeck\n")
                .append("1 Sol Ring\n1 Arcane Signet\n1 Prodigal Sorcerer\n1 Grizzly Bears\n1 Lightning Bolt\n1 Divination\n")
                .append("1 Hill Giant\n1 Llanowar Elves\n1 Rampant Growth\n1 Cultivate\n")
                .append("30 Mountain\n30 Island\n29 Forest\n").toString();
        DeckImport.Result deck = DeckImport.parse(list);
        GoldfishConfig cfg = new GoldfishConfig();
        cfg.checkpoints = List.of(1, 3, 5);
        for (Objective o : List.of(Objective.DAMAGE, Objective.MANA)) {
            List<String> order = GoldfishRunner.libraryOrder(deck.main, null, 42, false);
            GameRun.Result a = GameRun.goldfish(DeckImport.toForgeDeck(deck), cfg, o, 1, 42, order);
            GameRun.Result b = GameRun.goldfish(DeckImport.toForgeDeck(deck), cfg, o, 1, 42, order);
            assertEquals(a.checkpoints, b.checkpoints, o + ": metrics identical");
            assertEquals(a.openingHand, b.openingHand);
            assertEquals(a.log, b.log, o + ": play log identical");
        }
    }

    // ------------------------------------------------------------------ precon pods are replayable

    @Test
    void podGameReplaysIdenticallyFromItsSeed(@TempDir Path tmp) throws Exception {
        String list = Files.readString(Path.of(System.getProperty("bench.decks", "../decks"), "arcane-maelstrom-precon.txt"));
        DeckImport.Result deck = DeckImport.parse(list);
        PodConfig cfg = new PodConfig();
        cfg.trials = 1;
        cfg.baseSeed = 2;
        cfg.opponents = 2;
        PodRunner.PodResult a = PodRunner.run(deck, cfg, tmp.resolve("a"), new PodRunner.PodResult(), r -> { });
        PodRunner.PodResult b = PodRunner.run(deck, cfg, tmp.resolve("b"), new PodRunner.PodResult(), r -> { });
        assertEquals(a.trials.get(0).seats, b.trials.get(0).seats, "same pod and seating");
        assertEquals(a.trials.get(0).result, b.trials.get(0).result);
        assertEquals(a.trials.get(0).checkpoints, b.trials.get(0).checkpoints);
        String log = a.trials.get(0).log;
        assertEquals(gunzip(tmp.resolve("a").resolve("logs").resolve(log)), gunzip(tmp.resolve("b").resolve("logs").resolve(log)),
                "identical play log");
    }

    @Test
    void podGamesDoNotDependOnOtherGamesRunningAtTheSameTime(@TempDir Path tmp) throws Exception {
        // Forge numbers abilities and caches AI results in JVM-wide state; patches/forge/0003 scopes both per game.
        // Without it, three games side by side play differently from the same three games one at a time.
        String list = Files.readString(Path.of(System.getProperty("bench.decks", "../decks"), "arcane-maelstrom-precon.txt"));
        DeckImport.Result deck = DeckImport.parse(list);
        PodConfig cfg = new PodConfig();
        cfg.trials = 3;
        cfg.baseSeed = 5;
        cfg.opponents = 2;
        cfg.maxRounds = 6;
        cfg.threads = 1;
        PodRunner.PodResult one = PodRunner.run(deck, cfg, tmp.resolve("one"), new PodRunner.PodResult(), r -> { });
        cfg.threads = 3;
        PodRunner.PodResult three = PodRunner.run(deck, cfg, tmp.resolve("three"), new PodRunner.PodResult(), r -> { });
        for (int i = 0; i < cfg.trials; i++) {
            PodRunner.PodTrial a = one.trials.get(i);
            PodRunner.PodTrial b = three.trials.get(i);
            assertEquals(a.result, b.result, "seed " + a.seed);
            assertEquals(gunzip(tmp.resolve("one").resolve("logs").resolve(a.log)),
                    gunzip(tmp.resolve("three").resolve("logs").resolve(b.log)), "identical play log, seed " + a.seed);
        }
    }

    @Test
    void tournamentScheduleIsExhaustiveWhenItFitsAndBalancedWhenSampled() {
        TournamentRunner.Design d = new TournamentRunner.Design();
        List<int[]> all = TournamentRunner.schedule(16, 1820, 1, d);
        assertTrue(d.exhaustive);
        assertEquals(1820, all.size());
        assertEquals(1820, d.distinctPods, "every combination exactly once");
        assertEquals(455, d.podsPerDeckMin);
        assertEquals(455, d.podsPerDeckMax);
        assertEquals(91, d.pairMeetingsMin);
        assertEquals(91, d.pairMeetingsMax);
        assertTrue(d.seatGamesMax - d.seatGamesMin <= 1, "seats balanced per deck");
        TournamentRunner.Design s = new TournamentRunner.Design();
        List<int[]> sample = TournamentRunner.schedule(40, 500, 7, s);
        assertFalse(s.exhaustive);
        assertEquals(500, sample.size());
        assertEquals(500, s.distinctPods, "no repeated pod while unplayed combinations remain");
        assertEquals(50, s.podsPerDeckMin);
        assertEquals(50, s.podsPerDeckMax);
        assertTrue(s.pairMeetingsMax - s.pairMeetingsMin <= 3);
        assertTrue(s.seatGamesMax - s.seatGamesMin <= 2);
        // same seed, same schedule
        List<int[]> again = TournamentRunner.schedule(40, 500, 7, new TournamentRunner.Design());
        for (int i = 0; i < sample.size(); i++) {
            assertEquals(java.util.Arrays.toString(sample.get(i)), java.util.Arrays.toString(again.get(i)));
        }
    }

    @Test
    void tournamentSeedsSemifinalsAndReplaysIdenticallyWithMoreThreads(@TempDir Path tmp) throws Exception {
        TournamentConfig cfg = new TournamentConfig();
        for (java.io.File f : PodRunner.pool(null).subList(0, 16)) {
            cfg.entrants.add(TournamentConfig.Entry.precon(f.getName().replace(".dck", "")));
        }
        cfg.maxQualificationPods = 4;
        cfg.playoffGames = 1;
        cfg.maxRounds = 2;
        cfg.baseSeed = 3;
        cfg.threads = 1;
        TournamentRunner.TournamentResult a = TournamentRunner.run(cfg, tmp.resolve("a"), new TournamentRunner.TournamentResult(), null, r -> { });
        cfg.threads = 4;
        TournamentRunner.TournamentResult b = TournamentRunner.run(cfg, tmp.resolve("b"), new TournamentRunner.TournamentResult(), null, r -> { });
        assertEquals("done", a.status);
        assertEquals(4 + 4 + 1, a.totalGames);
        int[][] seeds = {{1, 8, 9, 16}, {2, 7, 10, 15}, {3, 6, 11, 14}, {4, 5, 12, 13}};
        for (int p = 0; p < 4; p++) {
            for (int k = 0; k < 4; k++) {
                assertEquals(a.standings.get(seeds[p][k] - 1).id, a.semifinals.get(p).entrants.get(k));
            }
            assertEquals(a.semifinals.get(p).winner, a.grandFinal.entrants.get(p));
        }
        assertEquals(TournamentReport.standingsCsv(a), TournamentReport.standingsCsv(b));
        // drop the seconds column (third from last: seconds, log, note)
        assertEquals(TournamentReport.gamesCsv(a).replaceAll(",[0-9.]+,([^,\\n]*),([^,\\n]*)\\n", ",$1,$2\n"),
                TournamentReport.gamesCsv(b).replaceAll(",[0-9.]+,([^,\\n]*),([^,\\n]*)\\n", ",$1,$2\n"), "same games apart from timings");
        assertEquals(a.champion, b.champion);

        // watching a replay (paced, paused, snapshots taken) replays the recorded game exactly
        TournamentRunner.GameRecord fin = a.grandFinal.games.get(0);
        GameWatch w = TournamentRunner.watchFor(a, fin);
        w.delayMs = 1;
        Thread pauser = new Thread(() -> {
            try {
                for (int i = 0; i < 3; i++) {
                    Thread.sleep(300);
                    w.paused = true;
                    Thread.sleep(200);
                    w.paused = false;
                }
            } catch (InterruptedException ignored) {
                // done
            }
        });
        pauser.setDaemon(true);
        pauser.start();
        TournamentRunner.GameRecord again = TournamentRunner.replay(a, fin, w, new Cancel());
        assertEquals(fin.end, again.end);
        assertEquals(fin.winner, again.winner);
        assertEquals(fin.gameTurns, again.gameTurns);
        assertArrayEquals(fin.placement, again.placement);
        GameWatch.Snapshot last = w.latest();
        assertTrue(last != null && last.over && last.seats.size() == 4, "the viewer saw the end of the game");
        assertFalse(w.lifeHistory().isEmpty());
    }

    private static String gunzip(Path p) throws Exception {
        try (GZIPInputStream in = new GZIPInputStream(Files.newInputStream(p))) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
