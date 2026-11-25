package pe.edu.pucp.tesis.spazia.shared;

import java.util.ArrayList;
import java.util.List;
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
}
