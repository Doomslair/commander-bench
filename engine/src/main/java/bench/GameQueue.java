package bench;

import bench.TournamentRunner.GameRecord;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The order a tournament's worker threads take games in. Games are independent (each has its own seed), so the order
 * changes only how long the whole stage takes, not any result: with every thread busy until the queue runs dry, the
 * stage ends when its last game ends, and a long game started last leaves the other threads idle while it finishes.
 * <p>
 * So a free thread takes the remaining game predicted to be longest, which is close to optimal (longest first) without
 * knowing the times in advance. A game's predicted time is the sum, over its seats, of the mean time of the finished
 * games that deck played in (the mean of all finished games for a deck that has none). Until some game has finished
 * there is nothing to predict from, and games go in schedule order.
 * <p>
 * Measured by replaying the recorded qualification times of the committed tournaments through this policy (four
 * threads): ghave-v2 2878 s in schedule order -> 2558 s (longest-first knowing every time: 2548 s); the 200-pod
 * tournaments with a 600 s limit 4177 -> 4186 s and 3705 -> 3665 s.
 */
final class GameQueue {
    private final List<GameRecord> remaining;
    private final Map<Integer, double[]> byEntrant = new HashMap<>(); // entrant -> {sum of seconds, games}
    private double sum;
    private int done;

    GameQueue(List<GameRecord> games) {
        this.remaining = new ArrayList<>(games);
    }

    /** A game already played (by an earlier run being resumed, or by a worker): its time informs the predictions. */
    synchronized void finished(GameRecord g) {
        if (g.millis <= 0 || "cancelled".equals(g.end)) {
            return;
        }
        double s = g.millis / 1000.0;
        sum += s;
        done++;
        for (int id : g.seats) {
            double[] a = byEntrant.computeIfAbsent(id, k -> new double[2]);
            a[0] += s;
            a[1]++;
        }
    }

    /** The next game to play, or null when none is left. */
    synchronized GameRecord next() {
        if (remaining.isEmpty()) {
            return null;
        }
        int best = 0;
        if (done > 0) {
            double bestEst = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < remaining.size(); i++) {
                double e = estimate(remaining.get(i));
                if (e > bestEst) { // ties keep schedule order
                    bestEst = e;
                    best = i;
                }
            }
        }
        return remaining.remove(best);
    }

    /** Drops every game not yet taken (a game failed, and the stage is abandoned). */
    synchronized void abandon() {
        remaining.clear();
    }

    double estimate(GameRecord g) {
        double mean = sum / done;
        double e = 0;
        for (int id : g.seats) {
            double[] a = byEntrant.get(id);
            e += a == null ? mean : a[0] / a[1];
        }
        return e;
    }
}
