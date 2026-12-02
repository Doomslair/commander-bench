package bench;

import java.util.Arrays;
import java.util.Collection;

/** Distribution summary over trials. Percentiles use linear interpolation between order statistics. */
public final class Stats {
    public int n;
    public double mean;
    public double median;
    public double p10;
    public double p25;
    public double p75;
    public double p90;
    public double min;
    public double max;

    public static Stats of(Collection<Double> values) {
        double[] v = values.stream().mapToDouble(Double::doubleValue).toArray();
        return of(v);
    }

    public static Stats of(double[] v) {
        Stats s = new Stats();
        s.n = v.length;
        if (v.length == 0) {
            return s;
        }
        double[] a = v.clone();
        Arrays.sort(a);
        s.min = a[0];
        s.max = a[a.length - 1];
        s.mean = Arrays.stream(a).sum() / a.length;
        s.median = pct(a, 0.5);
        s.p10 = pct(a, 0.1);
        s.p25 = pct(a, 0.25);
        s.p75 = pct(a, 0.75);
        s.p90 = pct(a, 0.9);
        return s;
    }

    static double pct(double[] sorted, double q) {
        if (sorted.length == 1) {
            return sorted[0];
        }
        double pos = q * (sorted.length - 1);
        int lo = (int) Math.floor(pos);
        int hi = (int) Math.ceil(pos);
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo);
    }

    /** Share of values at or above the threshold, in percent. */
    public static double pctAtLeast(Collection<Double> values, double threshold) {
        if (values.isEmpty()) {
            return 0;
        }
        long k = values.stream().filter(x -> x >= threshold).count();
        return 100.0 * k / values.size();
    }
}
