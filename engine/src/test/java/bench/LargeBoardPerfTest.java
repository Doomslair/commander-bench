package bench;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Large-board performance regression check (opt-in: -Dbench.perf=true, about two minutes). Times the AI's attack and
 * block decisions on the scale benchmark's boards at 516 permanents and fails when one is far above what the current
 * patches give. The limits are two to four times the times measured on the 4-core benchmark VM (more for the fastest), so
 * noise and a somewhat slower machine pass, while losing one of the indexes that took these boards from tens of
 * seconds to seconds (patches 0021-0028) fails: before 0027, lure took 15.3 s and pumps 21.5 s. Measured times are written to target/perf/large-boards.tsv for the record.
 */
@EnabledIfSystemProperty(named = "bench.perf", matches = "true")
class LargeBoardPerfTest {

    /** board, operation (part of its name), limit in seconds at 516 permanents, and the time this test measured with 0028. */
    private static final Object[][] LIMITS = {
        {"lure", "choose attackers", 3.0, 0.69},
        {"lure", "predict blocks", 0.3, 0.059},
        {"pumps", "choose attackers", 15.0, 3.97},
        {"pumps", "predict blocks", 0.5, 0.090},
        {"mixed", "choose attackers", 10.0, 3.77},
        {"bears", "choose attackers", 5.0, 1.59},
    };

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    @Test
    void attackAndBlockDecisionsStayFastOnLargeBoards() throws Exception {
        Path root = Path.of(System.getProperty("bench.root", ".."));
        TournamentConfig cfg = Json.read(root.resolve("docs/results/tournament-ghave-v2/config.json"), TournamentConfig.class);
        List<String> lines = new ArrayList<>();
        lines.add("board\toperation\tpermanents\tseconds\tlimit\tmeasured_0028");
        List<String> failures = new ArrayList<>();
        for (String board : new String[] {"lure", "pumps", "mixed", "bears"}) {
            List<ScaleBench.Row> rows = ScaleBench.run(cfg, new int[] {516}, 1, "choose attackers,predict blocks", board);
            for (Object[] l : LIMITS) {
                if (!l[0].equals(board)) {
                    continue;
                }
                for (ScaleBench.Row r : rows) {
                    if (r.op.contains((String) l[1])) {
                        double s = r.microsPerOp / 1e6;
                        lines.add(String.format(Locale.ROOT, "%s\t%s\t%d\t%.3f\t%.1f\t%.3f", board, r.op, r.permanents, s, (double) l[2], (double) l[3]));
                        if (s > (double) l[2]) {
                            failures.add(String.format(Locale.ROOT, "%s / %s: %.2f s, limit %.1f s", board, r.op, s, (double) l[2]));
                        }
                    }
                }
            }
        }
        Path out = root.resolve("engine/target/perf");
        Files.createDirectories(out);
        Files.write(out.resolve("large-boards.tsv"), lines);
        lines.forEach(System.out::println);
        assertTrue(failures.isEmpty(), "too slow: " + failures);
    }
}
