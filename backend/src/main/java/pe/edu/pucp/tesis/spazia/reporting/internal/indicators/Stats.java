package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Estadísticos de los indicadores y patrones (02 §6): percentil con interpolación lineal entre rangos (tipo 7 de Hyndman y Fan,
 * el de hojas de cálculo), media y Spearman con rangos promedio ante empates. Sin datos devuelven nulo, nunca cero (INV-03).
 */
public final class Stats {

    private Stats() {
    }

    public static Double mean(Collection<? extends Number> values) {
        if (values.isEmpty()) {
            return null;
        }
        double sum = 0;
        for (Number v : values) {
            sum += v.doubleValue();
        }
        return sum / values.size();
    }

    /** Percentil {@code p} en [0, 1]; nulo sin valores. */
    public static Double percentile(Collection<? extends Number> values, double p) {
        if (values.isEmpty()) {
            return null;
        }
        double[] sorted = values.stream().mapToDouble(Number::doubleValue).sorted().toArray();
        double h = (sorted.length - 1) * p;
        int lo = (int) Math.floor(h);
        int hi = Math.min(lo + 1, sorted.length - 1);
        return sorted[lo] + (h - lo) * (sorted[hi] - sorted[lo]);
    }

    public static Double median(Collection<? extends Number> values) {
        return percentile(values, 0.5);
    }

    /** Coeficiente de Spearman de pares {@code (x[i], y[i])}; nulo con menos de 10 pares o sin variación. */
    public static Double spearman(List<Double> x, List<Double> y) {
        if (x.size() != y.size() || x.size() < 10) {
            return null;
        }
        double[] rx = ranks(x);
        double[] ry = ranks(y);
        double mx = Arrays.stream(rx).average().orElse(0);
        double my = Arrays.stream(ry).average().orElse(0);
        double sxy = 0;
        double sxx = 0;
        double syy = 0;
        for (int i = 0; i < rx.length; i++) {
            sxy += (rx[i] - mx) * (ry[i] - my);
            sxx += (rx[i] - mx) * (rx[i] - mx);
            syy += (ry[i] - my) * (ry[i] - my);
        }
        return sxx == 0 || syy == 0 ? null : sxy / Math.sqrt(sxx * syy);
    }

    private static double[] ranks(List<Double> values) {
        Integer[] order = new Integer[values.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        Arrays.sort(order, (a, b) -> Double.compare(values.get(a), values.get(b)));
        double[] ranks = new double[order.length];
        int i = 0;
        while (i < order.length) {
            int j = i;
            while (j + 1 < order.length && values.get(order[j + 1]).equals(values.get(order[i]))) {
                j++;
            }
            double rank = (i + j) / 2.0 + 1;
            for (int k = i; k <= j; k++) {
                ranks[order[k]] = rank;
            }
            i = j + 1;
        }
        return ranks;
    }
}
