package bench;

import java.util.*;

import bench.TournamentRunner.GameRecord;
import bench.TournamentRunner.Playoff;
import bench.TournamentRunner.Standing;
import bench.TournamentRunner.TournamentResult;

/** Plain-text and CSV reports of a tournament. Every number comes from the recorded games. */
public final class TournamentReport {
    private TournamentReport() { }

    public static String text(TournamentResult r) {
        StringBuilder b = new StringBuilder();
        Map<Integer, String> name = names(r);
        b.append("COMMANDER TOURNAMENT  ").append(r.id == null ? "" : r.id).append("  (").append(r.status).append(")\n");
        if (r.error != null) {
            b.append("Error: ").append(r.error).append('\n');
        }
        b.append(r.entrants.size()).append(" decks, ").append(r.totalGames).append(" games played");
        if (!r.gamesByEnd.isEmpty()) {
            b.append(" (").append(String.join(", ", r.gamesByEnd.entrySet().stream().map(e -> e.getValue() + " " + e.getKey()).toList())).append(")");
        }
        b.append(", ").append(Ui0.duration(r.elapsedMs)).append(" of computer time\n");
        if (r.champion != null) {
            b.append("\nCHAMPION: ").append(name.get(r.champion));
            if (r.grandFinal != null) {
                b.append("  (grand final decided by ").append(r.grandFinal.decidedBy).append(")");
            }
            b.append('\n');
        }
        if (r.design != null) {
            b.append("\nQUALIFICATION  ").append(r.design.pods).append(" pods").append(r.design.exhaustive ? " (every combination)" : " (balanced sample of "
                    + r.design.combinations + " combinations)").append(", each deck in ").append(r.design.podsPerDeckMin)
                    .append(r.design.podsPerDeckMin == r.design.podsPerDeckMax ? "" : "–" + r.design.podsPerDeckMax).append(" pods\n");
        }
        if (!r.standings.isEmpty()) {
            b.append(String.format("%4s %-44s %6s %5s %6s %6s %6s %6s %6s %6s  %s%n", "Rank", "Deck", "Points", "Games", "AvgPl", "Win%",
                    "1st%", "2nd%", "3rd%", "4th%", "Result"));
            for (Standing s : r.standings) {
                b.append(String.format("%4d %-44s %6.1f %5d %6.2f %6.1f %6.1f %6.1f %6.1f %6.1f  %s%n", s.qualificationRank, cut(s.name, 44), s.points,
                        s.games, s.avgPlacement, 100 * s.winRate, 100 * s.placements[0], 100 * s.placements[1], 100 * s.placements[2],
                        100 * s.placements[3], outcome(s)));
            }
        }
        for (Playoff p : r.semifinals) {
            playoff(b, p, name);
        }
        if (r.grandFinal != null) {
            playoff(b, r.grandFinal, name);
        }
        if (r.champion != null) {
            b.append("\nFINAL RANKING\n");
            r.standings.stream().sorted(Comparator.comparingInt(s -> s.finalRank)).limit(16)
                    .forEach(s -> b.append(String.format("%4d  %-44s %s%n", s.finalRank, cut(s.name, 44), outcome(s))));
            b.append("  17+  ranked by qualification\n");
        }
        b.append("\nHOW IT WAS RUN\n");
        r.method.forEach(m -> b.append(" - ").append(m).append('\n'));
        b.append("\nLIMITATIONS\n");
        r.limitations.forEach(m -> b.append(" - ").append(m).append('\n'));
        return b.toString();
    }

    private static void playoff(StringBuilder b, Playoff p, Map<Integer, String> name) {
        b.append('\n').append(p.name.toUpperCase(Locale.ROOT));
        if (p.winner != null) {
            b.append("  winner: ").append(name.get(p.winner)).append(" (").append(p.decidedBy).append(")");
        }
        b.append('\n');
        for (int i = 0; i < p.entrants.size(); i++) {
            int id = p.entrants.get(i);
            double[] t = p.totals.get(id);
            b.append(String.format("  seed %2d  %-44s", p.qualificationRanks.get(i), cut(name.get(id), 44)));
            if (t != null) {
                b.append(String.format(" %5.1f pts  %d win(s)  avg place %.2f", t[0], (int) t[1], t[3] == 0 ? 0 : t[2] / t[3]));
            }
            b.append('\n');
        }
        for (GameRecord g : p.games) {
            b.append(String.format("    game %d  seed %d  %s%n", g.game + 1, g.seed, gameLine(g, name)));
        }
    }

    public static String gameLine(GameRecord g, Map<Integer, String> name) {
        if (g.end == null) {
            return "not played";
        }
        StringBuilder b = new StringBuilder();
        b.append(g.end);
        if (g.winner != null) {
            b.append(": ").append(name.get(g.winner)).append(" won");
        }
        b.append(" on game turn ").append(g.gameTurns);
        if (g.placement != null) {
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < g.seats.size(); i++) {
                idx.add(i);
            }
            idx.sort(Comparator.comparingDouble(i -> g.placement[i]));
            b.append("  |");
            for (int i : idx) {
                b.append(' ').append(place(g.placement[i])).append(' ').append(cut(name.get(g.seats.get(i)), 24));
                b.append(';');
            }
            b.setLength(b.length() - 1);
        } else if (g.note != null) {
            b.append(" (").append(g.note).append(")");
        }
        return b.toString();
    }

    public static String place(double p) {
        return p == Math.rint(p) ? "#" + (int) p : String.format("#%.1f", p);
    }

    static String outcome(Standing s) {
        switch (s.eliminatedIn == null ? "" : s.eliminatedIn) {
            case "champion":
                return "CHAMPION";
            case "final":
                return "finalist (#" + s.finalRank + ")";
            case "semifinal":
                return "out in semifinal";
            default:
                return s.qualificationRank <= 16 ? "" : "out in qualification";
        }
    }

    static Map<Integer, String> names(TournamentResult r) {
        Map<Integer, String> m = new HashMap<>();
        r.entrants.forEach(e -> m.put(e.id, e.name));
        return m;
    }

    private static String cut(String s, int n) {
        return s == null ? "" : s.length() <= n ? s : s.substring(0, n - 1) + "…";
    }

    /** One row per deck. */
    public static String standingsCsv(TournamentResult r) {
        StringBuilder b = new StringBuilder("qualification_rank,final_rank,deck,points,games,void_games,avg_placement,wins,win_rate,"
                + "p1st,p2nd,p3rd,p4th,seat1_games,seat2_games,seat3_games,seat4_games,result\n");
        for (Standing s : r.standings) {
            b.append(s.qualificationRank).append(',').append(s.finalRank).append(',').append(csv(s.name)).append(',')
                    .append(s.points).append(',').append(s.games).append(',').append(s.voidGames).append(',')
                    .append(String.format(Locale.ROOT, "%.4f", s.avgPlacement)).append(',').append(s.wins).append(',')
                    .append(String.format(Locale.ROOT, "%.4f", s.winRate));
            for (double p : s.placements) {
                b.append(',').append(String.format(Locale.ROOT, "%.4f", p));
            }
            for (int g : s.seatGames) {
                b.append(',').append(g);
            }
            b.append(',').append(s.eliminatedIn).append('\n');
        }
        return b.toString();
    }

    /** One row per seat per game. */
    public static String gamesCsv(TournamentResult r) {
        Map<Integer, String> name = names(r);
        StringBuilder b = new StringBuilder("stage,pod,game,seed,end,game_turns,seat,deck,points,placement,eliminated_on_turn,winner,seconds,log,note\n");
        for (GameRecord g : TournamentRunner.allGames(r)) {
            if (g.end == null) {
                continue;
            }
            for (int i = 0; i < g.seats.size(); i++) {
                b.append(g.stage).append(',').append(g.stage.equals("semifinal") ? TournamentRunner.POD_NAMES[g.pod] : String.valueOf(g.pod + 1))
                        .append(',').append(g.game + 1).append(',').append(g.seed).append(',').append(g.end).append(',').append(g.gameTurns)
                        .append(',').append(i + 1).append(',').append(csv(name.get(g.seats.get(i)))).append(',')
                        .append(g.points == null ? "" : g.points[i]).append(',').append(g.placement == null ? "" : g.placement[i]).append(',')
                        .append(g.eliminatedOnTurn == null || g.eliminatedOnTurn[i] == 0 ? "" : g.eliminatedOnTurn[i]).append(',')
                        .append(g.winner != null && g.winner.equals(g.seats.get(i)) ? 1 : 0).append(',')
                        .append(String.format(Locale.ROOT, "%.1f", g.millis / 1000.0)).append(',').append(g.log == null ? "" : g.log)
                        .append(',').append(csv(g.note)).append('\n');
            }
        }
        return b.toString();
    }

    private static String csv(String s) {
        return s == null ? "" : s.contains(",") || s.contains("\"") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    /** Small helpers shared with the UI, without a Swing dependency. */
    static final class Ui0 {
        static String duration(long ms) {
            long s = ms / 1000;
            return s >= 3600 ? String.format("%dh %02dm", s / 3600, s / 60 % 60) : s >= 60 ? String.format("%dm %02ds", s / 60, s % 60) : s + "s";
        }
    }
}
