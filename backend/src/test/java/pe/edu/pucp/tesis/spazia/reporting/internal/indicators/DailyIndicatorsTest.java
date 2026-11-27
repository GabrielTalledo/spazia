package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** CP-09 (núcleo): indicadores diarios frente a un cálculo de referencia escrito aparte, y nulo cuando falta el dato (INV-03). */
class DailyIndicatorsTest {

    private static final LocalDate DAY = LocalDate.of(2026, 1, 5);
    private static final Instant START = DAY.atStartOfDay(ZoneOffset.UTC).toInstant();
    private static final Instant END = START.plus(1, ChronoUnit.DAYS);

    private static DayInputs inputs(Map<String, Map<Instant, DayInputs.Minute>> env, Map<Instant, DayInputs.Occupancy> occ,
                                    List<DayInputs.Reservation> reservations, boolean node) {
        return new DayInputs(DAY, ZoneOffset.UTC, START, END, END, t -> true, 20, env.size(), env, occ, reservations, List.of(),
                List.of(), List.of(), List.of(), node, List.of());
    }

    @Test
    @DisplayName("IUV, temperatura, ocupación y exposición coinciden con el cálculo de referencia minuto a minuto")
    void matchesReferenceCalculation() {
        Random rnd = new Random(42);
        Map<Instant, DayInputs.Minute> uv = new HashMap<>();
        Map<Instant, DayInputs.Minute> temp = new HashMap<>();
        Map<Instant, DayInputs.Occupancy> occ = new HashMap<>();
        double maxUv = Double.NEGATIVE_INFINITY;
        int highUv = 0;
        double tempSum = 0;
        double occSum = 0;
        int exposure = 0;
        for (int m = 360; m < 1080; m++) {
            Instant t = START.plus(m, ChronoUnit.MINUTES);
            double u = Math.round(rnd.nextDouble() * 110) / 10.0;
            double tc = 18 + Math.round(rnd.nextDouble() * 120) / 10.0;
            double people = rnd.nextInt(6);
            uv.put(t, new DayInputs.Minute(u, u + 0.2));
            temp.put(t, new DayInputs.Minute(tc, tc));
            occ.put(t, new DayInputs.Occupancy(people, people >= 5));
            maxUv = Math.max(maxUv, u + 0.2);
            highUv += u >= 6 ? 1 : 0;
            tempSum += tc;
            occSum += people;
            exposure += u >= 8 && people > 0 ? 1 : 0;
        }
        Map<String, DailyIndicators.Value> v = DailyIndicators.compute(inputs(Map.of("uv_index", uv, "temperature", temp), occ, List.of(), false));

        assertThat(v.get("IND-01").value()).isCloseTo(maxUv, within(1e-9));
        assertThat(v.get("IND-02").value()).isEqualTo((double) highUv);
        assertThat(v.get("IND-03").value()).isCloseTo(tempSum / 720, within(1e-9));
        assertThat(v.get("IND-06").value()).isCloseTo(occSum / 720, within(1e-9));
        assertThat(v.get("IND-07").value()).isCloseTo(100 * occSum / 720 / 20, within(1e-9));
        assertThat(v.get("IND-11").value()).isEqualTo((double) exposure);
        assertThat(v.get("IND-03").completeness()).isCloseTo(720.0 / 1440, within(1e-9));
        assertThat(v.get("IND-22").value()).isCloseTo(50.0, within(1e-9));
    }

    @Test
    @DisplayName("INV-03: con nodo asignado y sin lecturas, todo indicador con completitud 0 es nulo, salvo IND-22 e IND-24, cuyo 0 % es una medida")
    void zeroCompletenessNeverCarriesValue() {
        Map<String, DailyIndicators.Value> v = DailyIndicators.compute(inputs(Map.of(), Map.of(), List.of(), true));
        // IND-24 = 0 % con nodo asignado y sin latidos es una medida (02 §6): un día caído, no ausencia de dato.
        assertThat(v.get("IND-24").value()).isZero();
        // IND-22 = 0 % con una variable ambiental asignada y ningún dato también es una medida; sin variables asignadas, nulo.
        assertThat(DailyIndicators.compute(inputs(Map.of("uv_index", Map.of()), Map.of(), List.of(), true)).get("IND-22").value())
                .isZero();
        assertThat(v.get("IND-22").value()).isNull();
        v.forEach((code, value) -> {
            if (value.completeness() == 0 && !DailyIndicators.isCoverageMeasure(code)) {
                assertThat(value.value()).as(code).isNull();
            }
        });
    }

    @Test
    @DisplayName("Sin datos los indicadores son nulos, no cero, e IND-18 no se calcula nunca")
    void absentDataIsNull() {
        Map<String, DailyIndicators.Value> v = DailyIndicators.compute(inputs(Map.of(), Map.of(), List.of(), false));
        for (String code : List.of("IND-01", "IND-02", "IND-03", "IND-06", "IND-07", "IND-08", "IND-09", "IND-11", "IND-14", "IND-15",
                "IND-20", "IND-22", "IND-23", "IND-24", "IND-30")) {
            assertThat(v.get(code).value()).as(code).isNull();
        }
        assertThat(v).doesNotContainKey("IND-18");
        assertThat(v.get("IND-19").value()).isZero();
    }

    @Test
    @DisplayName("Tasa de reserva y de cancelación salen del registro: 2 de 4 reservas canceladas, 3 h reservadas de 24")
    void bookingRatesFromRegister() {
        UUID a = UUID.randomUUID();
        List<DayInputs.Reservation> r = List.of(
                new DayInputs.Reservation(a, "confirmed", START.plus(8, ChronoUnit.HOURS), START.plus(10, ChronoUnit.HOURS)),
                new DayInputs.Reservation(a, "completed", START.plus(12, ChronoUnit.HOURS), START.plus(13, ChronoUnit.HOURS)),
                new DayInputs.Reservation(UUID.randomUUID(), "cancelled", START.plus(14, ChronoUnit.HOURS), START.plus(15, ChronoUnit.HOURS)),
                new DayInputs.Reservation(UUID.randomUUID(), "cancelled", START.plus(16, ChronoUnit.HOURS), START.plus(17, ChronoUnit.HOURS)));
        Map<String, DailyIndicators.Value> v = DailyIndicators.compute(inputs(Map.of(), Map.of(), r, false));
        assertThat(v.get("IND-13").value()).isCloseTo(100.0 * 180 / 1440, within(1e-9));
        assertThat(v.get("IND-14").value()).isCloseTo(50.0, within(1e-9));
        assertThat(v.get("IND-17").value()).isEqualTo(2.0);
    }
}
