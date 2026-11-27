package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Catálogo IND de 02 §6 (IND-01 a 26 y 30; RF-15, FE-46): fuente, operación, granularidad, gráfico y decisión de cada indicador, que
 * la interfaz muestra como definición visible. Cada indicador diario declara qué cifra guarda en {@code indicator_day} y cómo se
 * resume un rango. IND-04 e IND-05 son patrones (FE-76) y IND-18 no tiene fuente hasta FE-10 (F5): nunca se inventa su valor.
 */
public final class IndicatorCatalog {

    /** Diario (se guarda en {@code indicator_day}), patrón (se sirve por {@code /patterns}) o sin fuente. */
    public enum Kind { DAILY, PATTERN, UNAVAILABLE }

    /** Resumen de un rango a partir de los valores diarios no nulos. */
    public enum RangeOp { SUM, MEAN, MAX, MODE }

    /** Definición visible de un indicador. {@code audience} son los roles que lo ven. */
    public record Definition(String code, String name, String source, String operation, String granularity, String chart,
                             String decision, String unit, List<String> audience, boolean provisional, Kind kind, RangeOp rangeOp) {

        public boolean available() {
            return kind != Kind.UNAVAILABLE;
        }

        public boolean visibleTo(String role) {
            return audience.contains(role);
        }
    }

    private static final List<String> ALL = List.of("user", "operator", "admin");
    private static final List<String> STAFF = List.of("operator", "admin");
    private static final Map<String, Definition> BY_CODE = new LinkedHashMap<>();

    static {
        d("IND-01", "IUV máximo diario", "Agregado ambiental por minuto", "Máximo diario del IUV medido; la hora del máximo se ve en el perfil",
                "Día", "Barras con bandas de categoría OMS", "Días y horas de riesgo para programar actividades", "UV", ALL, RangeOp.MAX);
        d("IND-02", "Minutos con IUV alto o superior en el horario activo", "Agregado ambiental por minuto",
                "Conteo de minutos del horario activo con IUV de 6 o más (categorías alta, muy alta y extrema)", "Día, semana",
                "Barras apiladas", "Necesidad de sombra o de reprogramación", "min", ALL, RangeOp.SUM);
        d("IND-03", "Temperatura media diaria", "Agregado ambiental por minuto; fórmula del índice de calor",
                "Media de las medias por minuto del día; mínimo, máximo e índice de calor en la serie", "Día",
                "Línea con banda mínimo–máximo", "Avisos de hidratación y horarios", "°C", ALL, RangeOp.MEAN);
        p("IND-04", "Perfil horario por variable", "Agregado horario", "Mediana y percentiles 10 y 90 por hora del día",
                "Hora del día, rango elegido", "Banda de percentiles", "Patrón típico del espacio", ALL);
        p("IND-05", "Mapa de calor día × hora por variable", "Agregado horario", "Mediana por celda de día de semana y hora",
                "Hora × día de semana", "Mapa de calor con escala fija", "Patrones semanales de uso y de condición", STAFF);
        d("IND-06", "Ocupación media en el horario activo", "Conteo agregado por minuto",
                "Media de las personas contadas por minuto en el horario activo (suma de zonas)", "Hora, día", "Barras con bigotes",
                "Dimensionar apoyo y mantenimiento", "personas", ALL, RangeOp.MEAN);
        d("IND-07", "Tasa de ocupación", "Conteo agregado; capacidad del espacio",
                "Ocupación media del horario activo dividida por la capacidad, en %", "Día, semana", "Línea con meta",
                "Subuso o saturación del espacio", "%", STAFF, RangeOp.MEAN);
        d("IND-08", "Tiempo en nivel lleno", "Nivel de ocupación con histéresis", "Minutos del día con nivel de ocupación alto",
                "Día", "Barras", "Decidir ampliaciones o reglas de reserva", "min", STAFF, RangeOp.SUM);
        d("IND-09", "Hora pico del día", "Conteo agregado por minuto",
                "Hora local con la mayor ocupación media del día; en un rango, la más frecuente", "Semana", "Tabla o barras ordenadas",
                "Asignar personal y horarios de mantenimiento", "h", ALL, RangeOp.MODE);
        d("IND-10", "Uso libre frente a uso reservado", "Conteo y reservas",
                "Porcentaje de los minutos con personas que caen fuera de una reserva", "Semana", "Barras agrupadas",
                "Equilibrio entre uso libre y reservado", "%", STAFF, RangeOp.MEAN);
        d("IND-11", "Minutos de exposición con presencia", "Agregado ambiental y conteo por minuto",
                "Minutos con IUV de 8 o más y al menos una persona contada", "Día, semana", "Barras con meta",
                "Medir el riesgo real de exposición, no solo la radiación", "min", STAFF, RangeOp.SUM);
        d("IND-12", "Ocupación media durante IUV de 8 o más", "Agregado ambiental y conteo por minuto",
                "Media de personas contadas en los minutos con IUV de 8 o más", "Día, semana", "Línea",
                "Cuántas personas se benefician de una medida (toldo, aviso)", "personas", STAFF, RangeOp.MEAN);
        d("IND-13", "Tasa de reserva de franjas", "Reservas y horario del espacio",
                "Minutos reservados (sin canceladas) entre minutos del horario activo, en %", "Semana", "Línea por espacio",
                "Demanda de reservas por espacio", "%", STAFF, RangeOp.MEAN);
        d("IND-14", "Tasa de cancelación", "Reservas", "Reservas canceladas entre reservas que empiezan ese día, en %", "Semana",
                "Barras", "Ajustar plazos de cancelación", "%", STAFF, RangeOp.MEAN);
        d("IND-15", "Inasistencia estimada", "Reservas y conteo durante la franja",
                "Reservas con mediana de personas contadas menor que 1 entre reservas con al menos la mitad de la franja medida, en %",
                "Semana", "Barras (estimado)", "Liberación de franjas sin sanción", "%", STAFF, RangeOp.MEAN);
        d("IND-16", "Horas cerradas por mantenimiento y por cierre ambiental", "Cierres del calendario",
                "Suma de horas de cierres vigentes dentro del día, por cualquier motivo", "Semana, mes", "Barras apiladas por motivo",
                "Costo de oportunidad de los cierres", "h", STAFF, RangeOp.SUM);
        d("IND-17", "Reservas por usuario", "Reservas",
                "Mediana de reservas por persona entre quienes reservaron ese día (sin canceladas)", "Mes", "Histograma",
                "Equidad en el acceso al espacio", "reservas", STAFF, RangeOp.MEAN);
        BY_CODE.put("IND-18", new Definition("IND-18", "Eventos: inscritos frente a ocupación medida", "Eventos y conteo",
                "Cociente entre inscritos y ocupación medida; sin eventos con inscripción registrados no se calcula", "Evento",
                "Barras", "Planificación de eventos", null, STAFF, false, Kind.UNAVAILABLE, RangeOp.MEAN));
        d("IND-19", "Alertas abiertas", "Registro de alertas", "Conteo de alertas abiertas en el día, de toda severidad y regla",
                "Semana", "Barras apiladas", "Ajuste de reglas y umbrales", "alertas", STAFF, RangeOp.SUM);
        d("IND-20", "Tiempo hasta el reconocimiento", "Registro de alertas",
                "Mediana de minutos entre apertura y reconocimiento de las alertas abiertas en el día", "Semana", "Diagrama de caja",
                "Capacidad de respuesta del personal", "min", STAFF, RangeOp.MEAN);
        d("IND-21", "Duración de episodios de alerta", "Registro de alertas",
                "Mediana de minutos entre apertura y cierre de las alertas cerradas en el día", "Mes", "Barras",
                "Exposición prolongada y eficacia de medidas", "min", STAFF, RangeOp.MEAN);
        d("IND-22", "Completitud de datos", "Agregados por minuto",
                "Minutos con dato entre minutos esperados del horario activo, por variable ambiental habilitada, en %", "Día",
                "Línea con meta 95 %", "Confianza en las estadísticas (RNF-05)", "%", STAFF, RangeOp.MEAN);
        d("IND-23", "Edad del dato (p95)", "Ingesta", "Percentil 95 de segundos entre la marca del minuto y su escritura en la base",
                "Día", "Línea con meta", "Frescura del dato (RNF-01)", "s", STAFF, RangeOp.MEAN);
        d("IND-24", "Disponibilidad del nodo", "Latidos del nodo",
                "Ventanas de 10 minutos con al menos un latido entre ventanas transcurridas, en %", "Día, semana",
                "Línea y marcadores", "Mantenimiento del nodo", "%", STAFF, RangeOp.MEAN);
        d("IND-25", "Temperatura máxima del procesador del nodo", "Telemetría del nodo",
                "Máximo diario de la temperatura del procesador informada en los latidos", "Hora, día", "Líneas múltiples",
                "Prevenir fallas por calor, disco o enlace", "°C", STAFF, RangeOp.MAX);
        BY_CODE.put("IND-26", new Definition("IND-26", "Calidad del conteo", "Mensajes de conteo y latidos",
                "Media diaria de la proporción de capturas válidas, en %", "Día", "Barras apiladas y línea",
                "Salud del módulo de detección", "%", STAFF, true, Kind.DAILY, RangeOp.MEAN));
        d("IND-30", "Relación entre IUV y ocupación (exploratoria)", "Agregado ambiental y conteo por minuto",
                "Coeficiente de Spearman entre IUV y personas contadas por minuto; no indica causalidad", "Rango elegido",
                "Dispersión", "Exploración, no decisión automática", null, STAFF, RangeOp.MEAN);
    }

    private IndicatorCatalog() {
    }

    private static void d(String code, String name, String source, String operation, String granularity, String chart, String decision,
                          String unit, List<String> audience, RangeOp op) {
        BY_CODE.put(code, new Definition(code, name, source, operation, granularity, chart, decision, unit, audience, false,
                Kind.DAILY, op));
    }

    private static void p(String code, String name, String source, String operation, String granularity, String chart, String decision,
                          List<String> audience) {
        BY_CODE.put(code, new Definition(code, name, source, operation, granularity, chart, decision, null, audience, false,
                Kind.PATTERN, RangeOp.MEAN));
    }

    public static List<Definition> all() {
        return List.copyOf(BY_CODE.values());
    }

    public static Optional<Definition> find(String code) {
        return Optional.ofNullable(BY_CODE.get(code));
    }

    /** Códigos que se calculan por día y se guardan en {@code indicator_day}. */
    public static List<String> dailyCodes() {
        return BY_CODE.values().stream().filter(d -> d.kind() == Kind.DAILY).map(Definition::code).toList();
    }
}
