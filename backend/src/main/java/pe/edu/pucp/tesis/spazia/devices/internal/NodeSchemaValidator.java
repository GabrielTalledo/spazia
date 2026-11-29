package pe.edu.pucp.tesis.spazia.devices.internal;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Valida el cuerpo de cada mensaje del nodo contra su esquema de {@code contracts/schemas} (JSON Schema 2020-12, R14, decisión 4 del lote).
 * Los esquemas se empaquetan desde la fuente única del contrato; no hay copia en {@code backend/}.
 */
@Component
class NodeSchemaValidator {

    private static final String LOCATION = "classpath*:contract/schemas/*.schema.json";

    private final Map<String, Schema> schemas = new HashMap<>();

    NodeSchemaValidator(JsonMapper mapper) throws IOException {
        Map<String, String> sources = new HashMap<>();
        for (Resource resource : new PathMatchingResourcePatternResolver().getResources(LOCATION)) {
            try (InputStream in = resource.getInputStream()) {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                sources.put(mapper.readTree(text).path("$id").asString(), text);
            }
        }
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12, b -> b.schemas(sources));
        for (String kind : List.of("readings", "occupancy", "heartbeat", "event", "ack", "presence", "command", "validation")) {
            Schema schema = registry.getSchema(SchemaLocation.of("urn:spazia:schema:" + kind + ":1"));
            schema.initializeValidators();
            schemas.put(kind, schema);
        }
        // CSR de la rotación del certificado (ADR-0028 paso 2): su tipo de mensaje es csr y su esquema, cert-csr.
        Schema csr = registry.getSchema(SchemaLocation.of("urn:spazia:schema:cert-csr:1"));
        csr.initializeValidators();
        schemas.put("csr", csr);
        // Configuración deseada del Shadow (R24, D-07): validada antes de escribirlo.
        Schema config = registry.getSchema(SchemaLocation.of("urn:spazia:schema:node-config:2"));
        config.initializeValidators();
        schemas.put("node-config", config);
    }

    /** Errores del cuerpo contra el esquema del tipo; vacío si es válido. */
    List<Error> validate(String kind, JsonNode body) {
        return schemas.get(kind).validate(body);
    }
}
