package pe.edu.pucp.tesis.spazia.integration.internal.sta;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.devices.PublicNodeDirectory;
import pe.edu.pucp.tesis.spazia.integration.internal.sensorthings.SensorThingsController;

/**
 * API OGC SensorThings 1.1 de solo lectura en {@code /api/sta/v1.1} (OGC 18-088; ADR-0031): Things = nodos de los espacios del ámbito
 * de la clave y Locations = espacios. Reutiliza las consultas y la forma de las entidades de la fachada; la clave, la cuota y el
 * interruptor {@code sensorthings_facade} los resuelven sus mismos filtros.
 */
@RestController
class StaController {

    private static final String BASE = "/api/sta/v1.1";
    private static final List<String> SETS = List.of("Things", "Locations", "Datastreams", "Sensors", "ObservedProperties");

    private final SensorThingsController engine;
    private final PublicNodeDirectory nodes;
    private final String root;

    StaController(SensorThingsController engine, PublicNodeDirectory nodes,
                  @Value("${spazia.integration.sensorthings.base-url:http://localhost:5173}") String baseUrl) {
        this.engine = engine;
        this.nodes = nodes;
        this.root = baseUrl.replaceAll("/$", "") + BASE;
    }

    /** Documento raíz: los conjuntos de entidades disponibles. Las Observations se leen desde cada Datastream. */
    @GetMapping(BASE)
    ResponseEntity<?> index() {
        List<Map<String, String>> value = SETS.stream().map(name -> {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("url", root + "/" + name);
            return m;
        }).toList();
        return ResponseEntity.ok().header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("value", value));
    }

    @GetMapping(BASE + "/*/**")
    ResponseEntity<?> get(HttpServletRequest req) {
        return engine.serve(req, BASE, nodes::assigned);
    }
}
