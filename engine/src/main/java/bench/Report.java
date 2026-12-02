package bench;

import java.util.*;

/** Text, CSV and matched-seed comparison views of a goldfish result. */
public final class Report {
    private Report() { }

    static String fmt(double v) {
        if (Double.isNaN(v)) {
            return "";
        }
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.2f", v);
    }

    static String csvCell(String s) {
        if (s == null) {
            return "";
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }

    public static String text(GoldfishRunner.RunResult r) {
        StringBuilder sb = new StringBuilder();
        sb.append("Deck ").append(r.deck.name).append(" ").append(r.deck.commanders).append(" — ").append(r.config.trials)
                .append(" seeded trials, best found over switch turns ").append(r.config.switchTurns).append("\n");
        for (var oe : r.summary.entrySet()) {
            sb.append("\n[").append(oe.getKey()).append(" run]\n");
            sb.append(String.format("%-46s", "metric (median [p10–p90])"));
            for (int cp : r.config.checkpoints) {
                sb.append(String.format("%16s", "T" + cp));
            }
            sb.append('\n');
            for (var me : oe.getValue().entrySet()) {
                String label = r.metrics.stream().filter(d -> d.key().equals(me.getKey())).findFirst().map(Metrics.Def::label).orElse(me.getKey());
                sb.append(String.format("%-46s", label));
                for (int cp : r.config.checkpoints) {
                    Stats s = me.getValue().get(cp);
                    sb.append(String.format("%16s", s == null ? "" : fmt(s.median) + " [" + fmt(s.p10) + "–" + fmt(s.p90) + "]"));
                }
                sb.append('\n');
            }
            Map<String, Integer> f = r.flags.get(oe.getKey());
            if (f != null && (f.get("trialsWithUnboundedLoop") > 0 || f.get("trialsEndedEarly") > 0)) {
                sb.append("  flags: ").append(f).append('\n');
            }
        }
        return sb.toString();
    }

    /** One row per trial × objective × checkpoint × metric (best found), plus the summary rows. */
    public static String csv(GoldfishRunner.RunResult r) {
        StringBuilder sb = new StringBuilder("row,deck,deck_hash,seed,objective,checkpoint,metric,value,best_variant_switch_turn,median,p10,p25,p75,p90,mean,min,max,n\n");
        for (GoldfishRunner.Trial t : r.trials) {
            for (var oe : t.objectives.entrySet()) {
                for (var ce : oe.getValue().best.entrySet()) {
                    for (Metrics.Def d : Metrics.forObjective(oe.getKey())) {
                        Double v = ce.getValue().metrics.get(d.key());
                        sb.append("trial,").append(csvCell(r.deck.name)).append(',').append(r.deck.hash).append(',').append(t.seed).append(',')
                                .append(oe.getKey()).append(',').append(ce.getKey()).append(',').append(d.key()).append(',')
                                .append(v == null ? "" : fmt(v)).append(',').append(ce.getValue().switchTurn).append(",,,,,,,,,\n");
                    }
                }
            }
        }
        for (var oe : r.summary.entrySet()) {
            for (var me : oe.getValue().entrySet()) {
                for (var ce : me.getValue().entrySet()) {
                    Stats s = ce.getValue();
                    sb.append("summary,").append(csvCell(r.deck.name)).append(',').append(r.deck.hash).append(",,").append(oe.getKey()).append(',')
                            .append(ce.getKey()).append(',').append(me.getKey()).append(",,,")
                            .append(fmt(s.median)).append(',').append(fmt(s.p10)).append(',').append(fmt(s.p25)).append(',')
                            .append(fmt(s.p75)).append(',').append(fmt(s.p90)).append(',').append(fmt(s.mean)).append(',')
                            .append(fmt(s.min)).append(',').append(fmt(s.max)).append(',').append(s.n).append('\n');
                }
            }
        }
        return sb.toString();
    }

    public static final class CompareRow {
        public String objective;
        public String metric;
        public String label;
        public boolean primary;
        public int checkpoint;
        public int pairs;
        public double medianA;
        public double medianB;
        /** Median of the per-seed difference B − A. */
        public double medianDiff;
        public double meanDiff;
        public double p10Diff;
        public double p90Diff;
        public double pctBBetter;
        public double pctSame;
        public double pctBWorse;
    }

    public static final class Comparison {
        public String a;
        public String b;
        public String deckA;
        public String deckB;
        public boolean seedsMatched;
        public boolean librariesAligned;
        public List<String> warnings = new ArrayList<>();
        public List<CompareRow> rows = new ArrayList<>();
    }

    /** Matched-seed comparison: per seed, B's best-found value minus A's, at each checkpoint. */
    public static Comparison compare(GoldfishRunner.RunResult a, GoldfishRunner.RunResult b) {
        Comparison c = new Comparison();
        c.a = a.id;
        c.b = b.id;
        c.deckA = a.deck.name + " (" + a.deck.hash + ")";
        c.deckB = b.deck.name + " (" + b.deck.hash + ")";
        Map<Long, GoldfishRunner.Trial> ta = new HashMap<>();
        for (GoldfishRunner.Trial t : a.trials) {
            ta.put(t.seed, t);
        }
        Set<Long> common = new TreeSet<>();
        for (GoldfishRunner.Trial t : b.trials) {
            if (ta.containsKey(t.seed)) {
                common.add(t.seed);
            }
        }
        c.seedsMatched = common.size() == a.trials.size() && common.size() == b.trials.size();
        c.librariesAligned = a.id != null && a.id.equals(b.alignedTo);
        if (!c.seedsMatched) {
            c.warnings.add("Only " + common.size() + " seeds are shared; the comparison uses those.");
        }
        if (!c.librariesAligned) {
            c.warnings.add("Run B was not started as a revision of run A, so shared cards are not guaranteed the same library positions. Seeds still match.");
        }
        if (!Objects.equals(a.config.switchTurns, b.config.switchTurns) || a.config.opponents != b.config.opponents
                || !Objects.equals(a.config.mulligan, b.config.mulligan)) {
            c.warnings.add("Runs use different settings (switch turns, opponents or mulligan rule); differences mix deck and settings.");
        }
        Map<Long, GoldfishRunner.Trial> tb = new HashMap<>();
        for (GoldfishRunner.Trial t : b.trials) {
            tb.put(t.seed, t);
        }
        List<Integer> cps = new ArrayList<>(a.config.checkpoints);
        cps.retainAll(b.config.checkpoints);
        for (String obj : a.config.objectives) {
            if (!b.config.objectives.contains(obj)) {
                continue;
            }
            for (Metrics.Def d : Metrics.forObjective(obj)) {
                for (int cp : cps) {
                    List<Double> va = new ArrayList<>();
                    List<Double> vb = new ArrayList<>();
                    List<Double> diff = new ArrayList<>();
                    int better = 0;
                    int same = 0;
                    int worse = 0;
                    for (long s : common) {
                        GoldfishRunner.Cell ca = ta.get(s).objectives.get(obj).best.get(cp);
                        GoldfishRunner.Cell cb = tb.get(s).objectives.get(obj).best.get(cp);
                        if (ca == null || cb == null) {
                            continue;
                        }
                        double x = ca.metrics.getOrDefault(d.key(), 0.0);
                        double y = cb.metrics.getOrDefault(d.key(), 0.0);
                        va.add(x);
                        vb.add(y);
                        diff.add(y - x);
                        if (y > x) {
                            better++;
                        } else if (y == x) {
                            same++;
                        } else {
                            worse++;
                        }
                    }
                    if (diff.isEmpty()) {
                        continue;
                    }
                    CompareRow row = new CompareRow();
                    row.objective = obj;
                    row.metric = d.key();
                    row.label = d.label();
                    row.primary = d.primary();
                    row.checkpoint = cp;
                    row.pairs = diff.size();
                    row.medianA = Stats.of(va).median;
                    row.medianB = Stats.of(vb).median;
                    Stats sd = Stats.of(diff);
                    row.medianDiff = sd.median;
                    row.meanDiff = sd.mean;
                    row.p10Diff = sd.p10;
                    row.p90Diff = sd.p90;
                    row.pctBBetter = 100.0 * better / diff.size();
                    row.pctSame = 100.0 * same / diff.size();
                    row.pctBWorse = 100.0 * worse / diff.size();
                    c.rows.add(row);
                }
            }
        }
        return c;
    }

    /** Primary metric per objective and checkpoint, as a readable table (all metrics are in the CSV). */
    public static String compareText(Comparison c) {
        StringBuilder sb = new StringBuilder();
        sb.append("A = ").append(c.deckA).append(" [").append(c.a).append("]\n");
        sb.append("B = ").append(c.deckB).append(" [").append(c.b).append("]\n");
        for (String w : c.warnings) {
            sb.append("WARNING: ").append(w).append('\n');
        }
        sb.append(String.format("%n%-34s %4s %6s %10s %10s %11s %9s %9s%n",
                "objective: primary metric", "T", "pairs", "median A", "median B", "median B-A", "B better", "B worse"));
        for (CompareRow r : c.rows) {
            if (!r.primary) {
                continue;
            }
            sb.append(String.format("%-34s %4d %6d %10s %10s %11s %8.0f%% %8.0f%%%n",
                    (r.objective + ": " + r.label.trim()), r.checkpoint, r.pairs, fmt(r.medianA), fmt(r.medianB),
                    (r.medianDiff > 0 ? "+" : "") + fmt(r.medianDiff), r.pctBBetter, r.pctBWorse));
        }
        return sb.toString();
    }

    public static String compareCsv(Comparison c) {
        StringBuilder sb = new StringBuilder("run_a,run_b,objective,metric,checkpoint,pairs,median_a,median_b,median_diff_b_minus_a,mean_diff,p10_diff,p90_diff,pct_b_better,pct_same,pct_b_worse\n");
        for (CompareRow r : c.rows) {
            sb.append(c.a).append(',').append(c.b).append(',').append(r.objective).append(',').append(r.metric).append(',')
                    .append(r.checkpoint).append(',').append(r.pairs).append(',').append(fmt(r.medianA)).append(',')
                    .append(fmt(r.medianB)).append(',').append(fmt(r.medianDiff)).append(',').append(fmt(r.meanDiff)).append(',')
                    .append(fmt(r.p10Diff)).append(',').append(fmt(r.p90Diff)).append(',').append(fmt(r.pctBBetter)).append(',')
                    .append(fmt(r.pctSame)).append(',').append(fmt(r.pctBWorse)).append('\n');
        }
        return sb.toString();
    }
}
