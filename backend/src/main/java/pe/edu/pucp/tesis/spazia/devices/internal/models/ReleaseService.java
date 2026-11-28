package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Registro firmado de modelos y agentes (FE-64, D-26, ADR-0022, SPEC-023 R1 a R4, R15, R17, R18): manifiesto canónico con contador
 * monótono por tipo, verificación del artefacto y de la firma, y aprobación solo con todo verificado.
 */
@Service
class ReleaseService {

    private final JdbcClient jdbc;
    private final ReleaseStore releases;
    private final ArtifactStore artifacts;
    private final ManifestVerifier verifier;
    private final ModelProperties props;
    private final AuditTrail audit;
    private final Clock clock;
    private final String environment;
    private final SecureRandom random = new SecureRandom();

    ReleaseService(JdbcClient jdbc, ReleaseStore releases, ArtifactStore artifacts, ManifestVerifier verifier, ModelProperties props,
                   AuditTrail audit, Clock clock, @Value("${spazia.iot.environment:dev}") String environment) {
        this.jdbc = jdbc;
        this.releases = releases;
        this.artifacts = artifacts;
        this.verifier = verifier;
        this.props = props;
        this.audit = audit;
        this.clock = clock;
        this.environment = environment;
    }

    @Transactional
    Map<String, Object> register(ReleaseKind kind, JsonNode raw, Actor actor) {
        ReleaseBody body = ReleaseBody.parse(kind, raw);
        AgentParamsSchema params = kind == ReleaseKind.AGENT && raw.hasNonNull("params_schema")
                ? paramsOf(raw.get("params_schema")) : null;
        // Serializa el cálculo del contador: nunca se repite ni retrocede (las filas no se borran).
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(?))").param(kind.table).query((rs, n) -> 0).single();
        int counter = jdbc.sql("SELECT coalesce(max(counter), 0) + 1 FROM " + kind.table).query(Integer.class).single();
        UUID id = newId();
        String key = props.bucketPrefix() + kind.entity + "/" + id + "/" + body.name() + "-" + body.version() + ".tar";
        byte[] manifest = ManifestCanonicalizer.canonical(manifest(kind, body, counter));
        try {
            insert(kind, id, key, body, manifest, counter);
            if (params != null) {
                jdbc.sql("UPDATE agent_release SET params_schema = CAST(? AS jsonb), params_schema_sha256 = ? WHERE agent_release_id = ?")
                        .param(params.canonical()).param(params.sha256()).param(id).update();
            }
        } catch (DuplicateKeyException e) {
            throw ModelError.conflict("version", "Esa versión ya está registrada.");
        }
        audit(kind, "register", id, actor, body.version());
        ArtifactStore.Upload upload = artifacts.presignPut(key, body.sizeBytes(), body.sha256(), props.uploadUrlTtl());
        Map<String, Object> view = withParams(kind, releases.view(kind, id));
        view.put("upload", Map.of("url", upload.url(), "method", "PUT", "headers", upload.headers(),
                "expires_at", upload.expiresAt().toString()));
        return view;
    }

    /** La base guarda el JSON con espacios, así que su propio tope de 8 KB se comprueba antes de insertar. */
    private AgentParamsSchema paramsOf(JsonNode raw) {
        AgentParamsSchema schema = AgentParamsSchema.of(raw);
        boolean fits = jdbc.sql("SELECT octet_length(CAST(? AS jsonb)::text) <= 8192").param(schema.canonical())
                .query(Boolean.class).single();
        if (!fits) {
            throw AgentParamsSchema.invalid("El esquema de parámetros supera los 8 KB.");
        }
        return schema;
    }

    /** Añade a la vista de una versión del agente su esquema de parámetros y la huella; sin esquema no aparecen. */
    Map<String, Object> withParams(ReleaseKind kind, Map<String, Object> view) {
        if (kind == ReleaseKind.AGENT) {
            jdbc.sql("SELECT params_schema::text, params_schema_sha256 FROM agent_release "
                    + "WHERE agent_release_id = ? AND params_schema IS NOT NULL")
                    .param(view.get(kind.idColumn)).query((rs, n) -> {
                        view.put("params_schema", JsonMapper.shared().readTree(rs.getString(1)));
                        view.put("params_schema_sha256", rs.getString(2));
                        return 0;
                    }).list();
        }
        return view;
    }

    private Map<String, Object> manifest(ReleaseKind kind, ReleaseBody body, int counter) {
        Map<String, Object> m = new HashMap<>();
        m.put("v", 1);
        m.put("kind", kind.manifestKind());
        m.put("name", body.name());
        m.put("version", body.version());
        m.put("format", kind.format);
        m.put("size_bytes", body.sizeBytes());
        m.put("sha256", body.sha256());
        if (body.sourceWeightsSha256() != null) {
            m.put("source_weights_sha256", body.sourceWeightsSha256());
        }
        m.put("min_agent_version", body.minAgentVersion());
        m.put("target", "env:" + environment);
        m.put("counter", counter);
        m.put("issued_at", clock.instant().truncatedTo(ChronoUnit.SECONDS).toString());
        return m;
    }

    private void insert(ReleaseKind kind, UUID id, String key, ReleaseBody body, byte[] manifest, int counter) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put(kind.idColumn, id);
        row.put("version", body.version());
        row.put("artifact_key", key);
        row.put("size_bytes", body.sizeBytes());
        row.put("sha256", body.sha256());
        row.put("min_agent_version", body.minAgentVersion());
        row.put("manifest", manifest);
        row.put("counter", counter);
        row.put("status", "candidate");
        row.put("created_at", clock.instant().atOffset(ZoneOffset.UTC));
        if (kind == ReleaseKind.MODEL) {
            row.put("name", body.name());
            row.put("input_size", body.inputSize());
            row.put("source_weights_sha256", body.sourceWeightsSha256());
        }
        String columns = String.join(", ", row.keySet());
        String values = ":" + String.join(", :", row.keySet());
        jdbc.sql("INSERT INTO " + kind.table + " (" + columns + ") VALUES (" + values + ")").params(row).update();
        if (body.metrics() != null) {
            jdbc.sql("UPDATE model_version SET metrics = ?::jsonb WHERE model_version_id = ?")
                    .param(body.metrics().toString()).param(id).update();
        }
    }

    /** R2: tamaño y SHA-256 del objeto subido; la diferencia queda registrada como {@code mismatch} aunque responda 409. */
    @Transactional(noRollbackFor = ModelError.class)
    Map<String, Object> verifyArtifact(ReleaseKind kind, UUID id) {
        ReleaseStore.Release release = releases.lock(kind, id);
        ArtifactStore.Stored stored = artifacts.head(release.artifactKey())
                .orElseThrow(() -> ModelError.conflict("artifact", "Todavía no se subió el archivo."));
        boolean matches = stored.sizeBytes() == release.sizeBytes() && stored.sha256Hex().equals(release.sha256());
        Instant now = clock.instant();
        jdbc.sql("UPDATE " + kind.table + " SET artifact_status = :s, artifact_verified_at = :at WHERE " + kind.idColumn + " = :id")
                .param("s", matches ? "verified" : "mismatch").param("at", matches ? now.atOffset(ZoneOffset.UTC) : null,
                        java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .param("id", id).update();
        if (!matches) {
            throw ModelError.conflict("artifact", "El archivo subido no coincide con el tamaño o la huella declarados.");
        }
        return releases.view(kind, id);
    }

    /** R3: solo se guarda una firma que verifica sobre los bytes exactos del manifiesto. */
    @Transactional
    Map<String, Object> sign(ReleaseKind kind, UUID id, String signatureBase64, Actor actor) {
        ReleaseStore.Release release = candidate(kind, id);
        if (signatureBase64 == null || !signatureBase64.matches("^[A-Za-z0-9+/]{86}==$")) {
            throw ModelError.invalid("signature", "La firma debe ser Ed25519 en base64.");
        }
        byte[] signature = Base64.getDecoder().decode(signatureBase64);
        if (release.manifest() == null || !verifier.verify(release.manifest(), signature)) {
            throw new ModelError(422, "signature", "La firma no corresponde a este manifiesto.");
        }
        jdbc.sql("UPDATE " + kind.table + " SET signature = ?, signature_verified_at = ? WHERE " + kind.idColumn + " = ?")
                .param(signature).param(clock.instant().atOffset(ZoneOffset.UTC)).param(id).update();
        audit(kind, "sign", id, actor, release.version());
        return releases.view(kind, id);
    }

    @Transactional
    Map<String, Object> setMetrics(UUID id, JsonNode metrics, Actor actor) {
        ReleaseStore.Release release = candidate(ReleaseKind.MODEL, id);
        jdbc.sql("UPDATE model_version SET metrics = ?::jsonb WHERE model_version_id = ?")
                .param(ReleaseBody.metrics(metrics).toString()).param(id).update();
        audit(ReleaseKind.MODEL, "metrics", id, actor, release.version());
        return releases.view(ReleaseKind.MODEL, id);
    }

    /** R4 (INV-12): nunca sin métricas (modelo), firma y artefacto verificados; la base lo exige también. */
    @Transactional
    Map<String, Object> approve(ReleaseKind kind, UUID id, Actor actor) {
        ReleaseStore.Release release = candidate(kind, id);
        if (kind == ReleaseKind.MODEL && !release.hasMetrics()) {
            throw ModelError.conflict("metrics", "Faltan las métricas de evaluación.");
        }
        if (release.signature() == null) {
            throw ModelError.conflict("signature", "Falta la firma verificada.");
        }
        if (!"verified".equals(release.artifactStatus())) {
            throw ModelError.conflict("artifact", "Falta verificar el archivo subido.");
        }
        jdbc.sql("UPDATE " + kind.table + " SET status = 'approved', approved_by = ?, approved_at = ? WHERE " + kind.idColumn + " = ?")
                .param(actor.userId()).param(clock.instant().atOffset(ZoneOffset.UTC)).param(id).update();
        audit(kind, "approve", id, actor, release.version());
        return releases.view(kind, id);
    }

    @Transactional
    Map<String, Object> retire(UUID modelVersionId, Actor actor) {
        ReleaseStore.Release release = releases.lock(ReleaseKind.MODEL, modelVersionId);
        if (!releases.activeNodes(modelVersionId).isEmpty()) {
            throw ModelError.conflict("model_version_id", "La versión está activa en al menos un nodo.");
        }
        jdbc.sql("UPDATE model_version SET status = 'retired', retired_at = coalesce(retired_at, ?) WHERE model_version_id = ?")
                .param(clock.instant().atOffset(ZoneOffset.UTC)).param(modelVersionId).update();
        audit(ReleaseKind.MODEL, "retire", modelVersionId, actor, release.version());
        return releases.view(ReleaseKind.MODEL, modelVersionId);
    }

    private ReleaseStore.Release candidate(ReleaseKind kind, UUID id) {
        ReleaseStore.Release release = releases.lock(kind, id);
        if (!"candidate".equals(release.status())) {
            throw ModelError.conflict("status", "La versión ya no es candidata.");
        }
        return release;
    }

    private void audit(ReleaseKind kind, String action, UUID id, Actor actor, String version) {
        audit.user(kind.entity + "." + action, kind.entity, id, null, actor.userId(), Map.of("version", version));
    }

    /** UUID versión 7 (ordenable por tiempo), como el resto de claves. */
    private UUID newId() {
        long millis = clock.millis();
        return new UUID((millis << 16) | 0x7000L | random.nextInt(0x1000), 0x8000000000000000L | (random.nextLong() >>> 2));
    }
}
