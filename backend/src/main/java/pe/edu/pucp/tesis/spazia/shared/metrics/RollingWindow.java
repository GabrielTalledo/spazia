package pe.edu.pucp.tesis.spazia.shared.metrics;

import java.time.Clock;

/** Cubos de un minuto con total y errores 5xx de los últimos N minutos; evita que un ratio acumulado oculte un problema reciente. */
final class RollingWindow {

    private final Clock clock;
    private final long[] minute;
    private final long[] total;
    private final long[] errors;

    RollingWindow(Clock clock, int minutes) {
        this.clock = clock;
        this.minute = new long[minutes];
        this.total = new long[minutes];
        this.errors = new long[minutes];
    }

    private long now() {
        return clock.millis() / 60_000L;
    }

    synchronized void record(boolean error) {
        long m = now();
        int slot = (int) Math.floorMod(m, (long) minute.length);
        if (minute[slot] != m) {
            minute[slot] = m;
            total[slot] = 0;
            errors[slot] = 0;
        }
        total[slot]++;
        if (error) {
            errors[slot]++;
        }
    }

    /** Devuelve {total, errores} de los cubos aún vigentes. */
    synchronized long[] sum() {
        long m = now();
        long t = 0;
        long e = 0;
        for (int i = 0; i < minute.length; i++) {
            if (m - minute[i] < minute.length && minute[i] != 0) {
                t += total[i];
                e += errors[i];
            }
        }
        return new long[] {t, e};
    }
}
