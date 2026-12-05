package bench;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

/**
 * Plays every *.txt scenario in {@code -Dscen=DIR} (optionally only names containing {@code -Donly=TEXT}), four at a time,
 * and writes each game's log and P0's final zones next to it as *.out. A scenario is "turns=N" followed by a fixture
 * state; {@code $LIB} stands for the probe library and {@code $WASTES} for twenty Wastes. Settings come from the usual
 * properties ({@code -Dbench.landfallLands=false} ...). Skipped without {@code -Dscen}. Example:
 * {@code mvn -o test -Dtest=ScenarioFilesTest -Dscen=$PWD/../bench/scenarios/land}
 */
class ScenarioFilesTest {
    @Test void run() throws Exception {
        String dir = System.getProperty("scen");
        Assumptions.assumeTrue(dir != null);
        ForgeRuntime.init();
        List<Path> files = new ArrayList<>();
        try (var s = Files.list(Path.of(dir))) { s.filter(p -> p.toString().endsWith(".txt")).sorted().forEach(files::add); }
        String only = System.getProperty("only");
        ExecutorService pool = Executors.newFixedThreadPool(4);
        Map<Path, Future<String>> out = new LinkedHashMap<>();
        for (Path f : files) {
            if (only != null && !f.getFileName().toString().contains(only)) continue;
            out.put(f, pool.submit(() -> {
                List<String> lines = Files.readAllLines(f);
                int turns = Integer.parseInt(lines.get(0).replace("turns=", "").trim());
                String state = String.join("\n", lines.subList(1, lines.size())).replace("$LIB", CardProbeTest.LIBRARY).replace("$WASTES", Fixture.LIBRARY);
                Fixture.Outcome o = Fixture.play(state, turns, 7, true, true, false, g -> { });
                StringBuilder sb = new StringBuilder();
                for (String l : o.log()) if (!l.startsWith("Phase:") && !l.startsWith("Mulligan") && !l.startsWith("Mana:")) sb.append("  ").append(l).append('\n');
                for (int i = 0; i < 4; i++) { var p = o.player(i); sb.append("  END P").append(i).append(" life=").append(p.getLife()).append(p.getPoisonCounters() > 0 ? " poison=" + p.getPoisonCounters() : ""); for (var z : i == 0 ? List.of(forge.game.zone.ZoneType.Battlefield, forge.game.zone.ZoneType.Hand, forge.game.zone.ZoneType.Graveyard) : List.of(forge.game.zone.ZoneType.Battlefield)) { sb.append("\n    ").append(z).append(": "); for (var c : p.getCardsIn(z)) sb.append(c.getName()).append(c.isTapped() ? "(T)" : "").append(c.isSolved() ? "(solved)" : "").append(c.isFaceDown() ? "(face-down)" : "").append(c.getOwner() != p ? "(stolen)" : "").append(c.getCounters().isEmpty() ? "" : c.getCounters().toString()).append("; "); } sb.append("\n    library=").append(p.getCardsIn(forge.game.zone.ZoneType.Library).size()).append('\n'); }
                return sb.toString();
            }));
        }
        for (Map.Entry<Path, Future<String>> e : out.entrySet()) {
            String r = e.getValue().get();
            Files.writeString(Path.of(dir, e.getKey().getFileName().toString().replace(".txt", ".out")), r);
            System.out.println("##### " + e.getKey().getFileName() + "\n" + r);
        }
        pool.shutdown();
    }
}
