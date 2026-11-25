package pe.edu.pucp.tesis.spazia.shared;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;

/**
 * Reducción de series largas a un máximo de puntos con LTTB sobre el agregado (OC-02, RF-08): conserva el primero y el último y
 * en cada tramo el punto que forma el triángulo mayor, de modo que los picos sobreviven.
 */
public final class Lttb {

    private Lttb() {
    }

    /** Devuelve a lo sumo {@code threshold} puntos; {@code x} e {@code y} dan las coordenadas de cada elemento. */
    public static <T> List<T> downsample(List<T> data, int threshold, ToDoubleFunction<T> x, ToDoubleFunction<T> y) {
        int n = data.size();
        if (threshold >= n || threshold < 3) {
            return data;
        }
        List<T> out = new ArrayList<>(threshold);
        out.add(data.get(0));
        double every = (double) (n - 2) / (threshold - 2);
        int a = 0;
        for (int i = 0; i < threshold - 2; i++) {
            int nextStart = (int) Math.floor((i + 1) * every) + 1;
            int nextEnd = Math.min((int) Math.floor((i + 2) * every) + 1, n);
            double avgX = 0;
            double avgY = 0;
            for (int j = nextStart; j < nextEnd; j++) {
                avgX += x.applyAsDouble(data.get(j));
                avgY += y.applyAsDouble(data.get(j));
            }
            int len = Math.max(nextEnd - nextStart, 1);
            avgX /= len;
            avgY /= len;
            int start = (int) Math.floor(i * every) + 1;
            int end = nextStart;
            double ax = x.applyAsDouble(data.get(a));
            double ay = y.applyAsDouble(data.get(a));
            double best = -1;
            int chosen = start;
            for (int j = start; j < end; j++) {
                double area = Math.abs((ax - avgX) * (y.applyAsDouble(data.get(j)) - ay)
                        - (ax - x.applyAsDouble(data.get(j))) * (avgY - ay));
                if (area > best) {
                    best = area;
                    chosen = j;
                }
            }
            out.add(data.get(chosen));
            a = chosen;
        }
        out.add(data.get(n - 1));
        return out;
    }

    /**
     * Reduce a {@code max} puntos conservando extremos (OC-02): el primero, el último, el de menor {@code low}, el de mayor
     * {@code high} y el inicio de cada hueco (media nula, hasta {@code max/5}); el resto lo reparte LTTB sobre la media.
     */
    public static <T> List<T> reduceKeepingExtremes(List<T> grid, int max, ToDoubleFunction<T> x, Function<T, Double> mean,
            Function<T, Double> low, Function<T, Double> high) {
        if (grid.size() <= max) {
            return grid;
        }
        Set<T> forced = Collections.newSetFromMap(new IdentityHashMap<>());
        forced.add(grid.get(0));
        forced.add(grid.get(grid.size() - 1));
        T lo = null;
        T hi = null;
        int gaps = 0;
        boolean inGap = false;
        for (T p : grid) {
            Double l = low.apply(p);
            Double h = high.apply(p);
            if (l != null && (lo == null || l < low.apply(lo))) {
                lo = p;
            }
            if (h != null && (hi == null || h > high.apply(hi))) {
                hi = p;
            }
            boolean gap = mean.apply(p) == null;
            if (gap && !inGap && gaps < max / 5) {
                forced.add(p);
                gaps++;
            }
            inGap = gap;
        }
        if (lo != null) {
            forced.add(lo);
        }
        if (hi != null) {
            forced.add(hi);
        }
        List<T> valid = grid.stream().filter(p -> mean.apply(p) != null && !forced.contains(p)).toList();
        int budget = max - forced.size();
        List<T> out = new ArrayList<>(budget >= 3 ? downsample(valid, budget, x, p -> mean.apply(p)) : List.of());
        out.addAll(forced);
        out.sort((a, b) -> Double.compare(x.applyAsDouble(a), x.applyAsDouble(b)));
        return out;
    }
}
