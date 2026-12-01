package pe.edu.pucp.tesis.spazia.integration.internal.sensorthings;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.PublicNodeDirectory.PublicNode;
import pe.edu.pucp.tesis.spazia.integration.internal.PublicReadModel.SpaceCard;

/**
 * Traduce espacios, variables y agregados horarios a entidades SensorThings 1.1 (SPEC-030 R15; FE-89). Los enlaces
 * {@code @iot.selfLink} y {@code @iot.navigationLink} son absolutos, como pide OGC 1.1, y parten del origen público configurado
 * ({@code spazia.integration.sensorthings.base-url}), porque detrás de la CDN el host de la petición no es el que ve el cliente.
 */
@Component
class SensorThingsMapper {

    static final String OCCUPANCY = "occupancy";
    private static final String MEASUREMENT = "http://www.opengis.net/def/observationType/OGC-OM/2.0/OM_Measurement";

    /** Descripción en español claro de cada variable conocida del catálogo; otra variable usa su código. */
    private static final Map<String, String> LABELS = Map.of(
            "temperature", "Temperatura del aire",
            "relative_humidity", "Humedad relativa del aire",
            "uv_index", "Índice ultravioleta",
            OCCUPANCY, "Personas presentes en el espacio");
    /** Unidad del catálogo → nombre y definición UCUM. */
    private static final Map<String, String[]> UNITS = Map.of(
            "°C", new String[] {"Grado Celsius", "http://unitsofmeasure.org/ucum#Cel"},
            "%", new String[] {"Porcentaje", "http://unitsofmeasure.org/ucum#%25"},
            "UV", new String[] {"Índice UV", "http://unitsofmeasure.org/ucum#%7BUV%7D"},
            "people", new String[] {"Personas", "http://unitsofmeasure.org/ucum#%7Bpersons%7D"});

    /** Flujo de datos: espacio y código de variable. */
    record Flow(UUID space, String code) {
        String id() {
            return space + "~" + code;
        }
    }

    private final String origin;
    private final String root;

    @Autowired
    SensorThingsMapper(@Value("${spazia.integration.sensorthings.base-url:http://localhost:5173}") String baseUrl) {
        this(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl, SensorThingsController.BASE);
    }

    private SensorThingsMapper(String origin, String basePath) {
        this.origin = origin;
        this.root = origin + basePath;
    }

    /** El mismo traductor con los enlaces de otra variante de la fachada. */
    SensorThingsMapper at(String basePath) {
        return new SensorThingsMapper(origin, basePath);
    }

    /** Raíz absoluta de la fachada, sin barra final. */
    String root() {
        return root;
    }

    Map<String, Object> thing(UUID space, SpaceCard c) {
        Map<String, Object> m = base(space.toString(), "Things");
        m.put("name", c.name());
        m.put("description", "Espacio recreativo con datos públicos agregados por hora.");
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("category", c.kind());
        props.put("timezone", c.timezone());
        props.put("capacity", c.capacity());
        m.put("properties", props);
        return thingLinks(m, space.toString(), space);
    }

    /** Thing de la variante por nodos: nombre genérico e identificador opaco, sin datos del dispositivo (ADR-0026). */
    Map<String, Object> nodeThing(PublicNode node, SpaceCard c) {
        Map<String, Object> m = base(node.publicId(), "Things");
        m.put("name", "Nodo " + node.number());
        m.put("description", "Nodo de medición del espacio " + c.name() + "; sus flujos de datos son los agregados del espacio.");
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("category", c.kind());
        props.put("timezone", c.timezone());
        m.put("properties", props);
        return thingLinks(m, node.publicId(), node.spaceId());
    }

    /** Navegaciones de un Thing; {@code _space} es interna y nunca sale en la respuesta. */
    private Map<String, Object> thingLinks(Map<String, Object> m, String id, UUID space) {
        m.put("Locations@iot.navigationLink", link("Things", id) + "/Locations");
        m.put("Datastreams@iot.navigationLink", link("Things", id) + "/Datastreams");
        m.put("_space", space);
        return m;
    }

    /** Ubicación aproximada: centro del contorno del espacio; sin contorno, la entidad va sin {@code location} [SUPUESTO]. */
    Map<String, Object> location(UUID space, SpaceCard c) {
        Map<String, Object> m = base(space.toString(), "Locations");
        m.put("name", c.name());
        m.put("description", "Centro aproximado del contorno del espacio.");
        m.put("encodingType", "application/geo+json");
        if (c.latitude() != null && c.longitude() != null) {
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("type", "Point");
            point.put("coordinates", List.of(c.longitude(), c.latitude()));
            m.put("location", point);
        }
        return m;
    }

    Map<String, Object> datastream(Flow ds, String spaceName, String unit) {
        Map<String, Object> m = base(ds.id(), "Datastreams");
        m.put("name", label(ds.code()) + " · " + spaceName);
        m.put("description", "Agregado horario (media, mínimo, máximo y minutos con dato) de " + label(ds.code()).toLowerCase()
                + " en " + spaceName + ".");
        m.put("observationType", MEASUREMENT);
        String[] ucum = UNITS.getOrDefault(unit, new String[] {unit, "http://unitsofmeasure.org/ucum"});
        Map<String, Object> uom = new LinkedHashMap<>();
        uom.put("name", ucum[0]);
        uom.put("symbol", unit);
        uom.put("definition", ucum[1]);
        m.put("unitOfMeasurement", uom);
        m.put("phenomenonTime", null);
        m.put("Thing@iot.navigationLink", link("Things", ds.space().toString()));
        m.put("Sensor@iot.navigationLink", link("Sensors", ds.code()));
        m.put("ObservedProperty@iot.navigationLink", link("ObservedProperties", ds.code()));
        m.put("Observations@iot.navigationLink", link("Datastreams", ds.id()) + "/Observations");
        m.put("_datastream", ds);
        return m;
    }

    Map<String, Object> observedProperty(String code) {
        Map<String, Object> m = base(code, "ObservedProperties");
        m.put("name", code);
        m.put("definition", "https://spazia.pe/variables#" + code);
        m.put("description", label(code));
        return m;
    }

    Map<String, Object> sensor(String code) {
        Map<String, Object> m = base(code, "Sensors");
        m.put("name", "Medición de " + label(code).toLowerCase());
        m.put("description", "Clase genérica de medición de la plataforma; no identifica dispositivos.");
        m.put("encodingType", "text/plain");
        m.put("metadata", OCCUPANCY.equals(code)
                ? "Conteo de personas en el nodo de borde; solo se publican agregados horarios, nunca imágenes."
                : "Lecturas por minuto validadas contra el rango del catálogo y agregadas por hora.");
        return m;
    }

    /** Un punto de la serie horaria ({@code ts}, {@code mean}, {@code min}, {@code max}, {@code n}) como Observation. */
    Map<String, Object> observation(Flow ds, Map<String, Object> point) {
        Instant ts = Instant.parse((String) point.get("ts"));
        Map<String, Object> m = base(ds.id() + "~" + ts.getEpochSecond(), "Observations");
        m.put("phenomenonTime", ts + "/" + ts.plus(Duration.ofHours(1)));
        m.put("resultTime", null);
        m.put("result", point.get("mean"));
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("min", point.get("min"));
        params.put("max", point.get("max"));
        params.put("n", point.get("n"));
        m.put("parameters", params);
        m.put("Datastream@iot.navigationLink", link("Datastreams", ds.id()));
        m.put("_datastream", ds);
        return m;
    }

    private static String label(String code) {
        return LABELS.getOrDefault(code, code);
    }

    private Map<String, Object> base(String id, String set) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("@iot.id", id);
        m.put("@iot.selfLink", link(set, id));
        return m;
    }

    String link(String set, String id) {
        return root + "/" + set + "('" + id + "')";
    }
}
