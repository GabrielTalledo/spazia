package pe.edu.pucp.tesis.spazia.space.internal;

import java.util.List;
import java.util.Map;

/**
 * Rangos de referencia de las capas de calor del mapa (SD-02, ADR-0012): UV según la OMS, calor según el índice del servicio
 * meteorológico de EE. UU. (en °C), humedad según las categorías del catálogo y ocupación según los umbrales del propio espacio
 * (0,4 y 0,8 de la capacidad por defecto). El servidor los calcula y no los guarda; solo lo que el operador cambia va a la base.
 */
final class MapLayerDefaults {

    /** Tramo {@code [from, to)}; nulo en el extremo abierto. */
    record Band(Double from, Double to, String level) {
    }

    /** Capa de referencia: unidad, tramos y fuente. */
    record Layer(String unit, List<Band> bands, String reference) {
    }

    static final List<String> LAYERS = List.of("occupancy", "temperature", "humidity", "uv");
    static final List<String> LEVELS = List.of("low", "moderate", "high", "very_high", "extreme");

    private MapLayerDefaults() {
    }

    static Layer of(String layer, double occupancyLow, double occupancyHigh) {
        return switch (layer) {
            case "uv" -> new Layer("índice", List.of(new Band(null, 3.0, "low"), new Band(3.0, 6.0, "moderate"),
                    new Band(6.0, 8.0, "high"), new Band(8.0, 11.0, "very_high"), new Band(11.0, null, "extreme")), "OMS");
            case "temperature" -> new Layer("°C", List.of(new Band(null, 27.0, "low"), new Band(27.0, 32.0, "moderate"),
                    new Band(32.0, 39.0, "high"), new Band(39.0, 52.0, "very_high"), new Band(52.0, null, "extreme")), "NWS");
            case "humidity" -> new Layer("%", List.of(new Band(null, 30.0, "moderate"), new Band(30.0, 70.0, "low"),
                    new Band(70.0, null, "moderate")), "Catálogo de variables");
            case "occupancy" -> new Layer("ratio", List.of(new Band(null, occupancyLow, "low"),
                    new Band(occupancyLow, occupancyHigh, "moderate"), new Band(occupancyHigh, null, "high")), "Capacidad del espacio");
            default -> throw new IllegalArgumentException(layer);
        };
    }

    /** Motivo por el que los tramos no son válidos (422), o nulo si lo son: de 2 a 6, crecientes, contiguos y abiertos en los extremos. */
    static String invalid(List<Band> bands) {
        if (bands.size() < 2 || bands.size() > 6) {
            return "Una capa lleva de 2 a 6 tramos.";
        }
        for (int i = 0; i < bands.size(); i++) {
            Band b = bands.get(i);
            if (!LEVELS.contains(b.level())) {
                return "El nivel del tramo " + (i + 1) + " no es válido.";
            }
            if ((i == 0) != (b.from() == null) || (i == bands.size() - 1) != (b.to() == null)) {
                return "El primer tramo no lleva límite inferior y el último no lleva límite superior.";
            }
            if (b.from() != null && b.to() != null && b.from() >= b.to()) {
                return "Los límites de cada tramo deben ir en orden creciente.";
            }
            if (i > 0 && !bands.get(i - 1).to().equals(b.from())) {
                return "Los tramos deben ser contiguos, sin huecos ni solapes.";
            }
        }
        return null;
    }

    static Map<String, Object> asMap(Band b) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        if (b.from() != null) {
            m.put("from", b.from());
        }
        if (b.to() != null) {
            m.put("to", b.to());
        }
        m.put("level", b.level());
        return m;
    }
}
