package pe.edu.pucp.tesis.spazia.devices.internal.models;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.devices.ModelDeployments;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SPEC-023 (FE-64, FE-65, INV-12, CP-38): registro firmado con un par efímero, aprobación condicionada y despliegue con canario. */
@SpringBootTest(properties = "spazia.devices.models.jobs.poller-enabled=false")
@AutoConfigureMockMvc
class ModelLifecycleApiTest {

    private static final KeyPair KEYS = keys();
    private static final String HASH = "a".repeat(64);

    @DynamicPropertySource
    static void signingKey(DynamicPropertyRegistry registry) {
        registry.add("spazia.devices.models.signing-public-key",
                () -> Base64.getEncoder().encodeToString(KEYS.getPublic().getEncoded()));
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ArtifactStore artifacts;
    @Autowired
    JobsGateway gateway;
    @Autowired
    JobStatusPoller poller;
    @Autowired
    ModelDeployments deployments;

    private final JsonMapper json = JsonMapper.builder().build();

    private static KeyPair keys() {
        try {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String session(boolean totp) throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', 'admin', 'active')
                """).param("u", user).param("email", user + "@example.org").update();
        String token = UUID.randomUUID().toString();
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent)
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', :mfa, '10.0.0.0', 'prueba')
                """).param("h", hash).param("u", user).param("mfa", totp).update();
        return token;
    }

    private String call(String token, MockHttpServletRequestBuilder request, String body, int expected) throws Exception {
        request.cookie(new Cookie("__Host-session", token)).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        var response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expected);
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    private static String signature(PrivateKey key, byte[] bytes) throws Exception {
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(key);
        signer.update(bytes);
        return "{\"signature\":\"" + Base64.getEncoder().encodeToString(signer.sign()) + "\"}";
    }

    private static String version() {
        return "1.0." + ThreadLocalRandom.current().nextInt(1_000_000);
    }

    private String registration(String version) {
        return """
                {"name":"people","version":"%s","sha256":"%s","status":"candidate","size_bytes":1000,"min_agent_version":"1.0.0",
                 "source_weights_sha256":"%s"}""".formatted(version, HASH, HASH);
    }

    /** Registra, sube, firma, mide y aprueba una versión; devuelve su identificador. */
    private String approved(String token) throws Exception {
        JsonNode created = json.readTree(call(token, post("/api/v1/model-versions"), registration(version()), 201));
        String base = "/api/v1/model-versions/" + created.path("model_version_id").asString();
        upload(created.path("model_version_id").asString(), HASH);
        call(token, post(base + "/artifact/verify"), null, 200);
        String manifest = call(token, get(base + "/manifest"), null, 200);
        call(token, put(base + "/signature"), signature(KEYS.getPrivate(), manifest.getBytes(StandardCharsets.UTF_8)), 200);
        call(token, put(base + "/metrics"), METRICS, 200);
        call(token, post(base + "/approve"), null, 200);
        return created.path("model_version_id").asString();
    }

    private static final String METRICS = """
            {"precision":0.9,"recall":0.8,"mae":0.4,"interval_coverage":0.9,"dataset_label":"conjunto local","evaluated_at":"2026-11-20"}""";

    private void upload(String id, String hash) {
        String key = jdbc.sql("SELECT artifact_key FROM model_version WHERE model_version_id = ?::uuid").param(id)
                .query(String.class).single();
        ((InMemoryArtifactStore) artifacts).put(key, 1000, hash);
    }

    @Test
    @DisplayName("INV-12: no se aprueba sin artefacto, firma y métricas verificadas, ni por la API ni en la base")
    void approvalNeedsEverythingVerified() throws Exception {
        String admin = session(true);
        JsonNode created = json.readTree(call(admin, post("/api/v1/model-versions"), registration(version()), 201));
        String id = created.path("model_version_id").asString();
        String base = "/api/v1/model-versions/" + id;
        String manifest = call(admin, get(base + "/manifest"), null, 200);
        assertThat(call(admin, get(base + "/manifest"), null, 200)).isEqualTo(manifest);
        assertThat(manifest).startsWith("{\"counter\":").contains("\"kind\":\"model\"").doesNotContain(" ");

        upload(id, HexFormat.of().formatHex(new byte[32]));
        call(admin, post(base + "/artifact/verify"), null, 409);
        assertThat(json.readTree(call(admin, get(base), null, 200)).path("artifact_status").asString()).isEqualTo("mismatch");
        upload(id, HASH);
        call(admin, post(base + "/artifact/verify"), null, 200);
        byte[] bytes = manifest.getBytes(StandardCharsets.UTF_8);
        call(admin, put(base + "/signature"), signature(keys().getPrivate(), bytes), 422);
        call(admin, post(base + "/approve"), null, 409);
        call(admin, put(base + "/signature"), signature(KEYS.getPrivate(), bytes), 200);
        call(admin, post(base + "/approve"), null, 409);
        assertThatThrownBy(() -> jdbc.sql("UPDATE model_version SET status = 'approved' WHERE model_version_id = ?::uuid").param(id)
                .update()).hasMessageContaining("ck_model_version_approved");
        call(admin, put(base + "/metrics"), METRICS, 200);
        call(session(false), post(base + "/approve"), null, 403);
        assertThat(json.readTree(call(admin, post(base + "/approve"), null, 200)).path("status").asString()).isEqualTo("approved");
    }

    @Test
    @DisplayName("CP-38: primero solo el canario; sano pasa al resto y, si falla, se aborta sin tocar los demás")
    void canaryGatesTheRestOfTheRollout() throws Exception {
        String admin = session(true);
        IngestFixture fx = new IngestFixture(jdbc);
        // Un espacio admite un solo nodo a la vez: la flota de la prueba usa tres espacios.
        List<UUID> spaces = List.of(fx.space(1), fx.space(1), fx.space(1));
        List<UUID> nodes = spaces.stream().map(fx::node).toList();
        InMemoryJobsGateway jobs = (InMemoryJobsGateway) gateway;

        String first = approved(admin);
        String rollout = deploy(admin, first, nodes);
        String canaryJob = "tesis-spazia-" + rollout + "-c";
        String restJob = "tesis-spazia-" + rollout + "-r";
        assertThat(jobs.job(canaryJob).orElseThrow().nodeIds()).containsExactly(nodes.get(0));
        assertThat(jobs.job(canaryJob).orElseThrow().document()).contains("${aws:iot:s3-presigned-url:").contains("\"manifest\"");
        assertThat(jobs.job(restJob)).isEmpty();
        jobs.report(canaryJob, nodes.get(0), "SUCCEEDED", null);
        poller.poll();
        assertThat(jobs.job(restJob).orElseThrow().nodeIds()).containsExactlyInAnyOrder(nodes.get(1), nodes.get(2));
        nodes.subList(1, 3).forEach(n -> jobs.report(restJob, n, "SUCCEEDED", null));
        poller.poll();
        assertThat(state(admin, rollout)).isEqualTo("succeeded");
        assertThat(spaces.stream().flatMap(s -> deployments.activeModelsInSpace(s).stream())).hasSize(3)
                .allSatisfy(m -> assertThat(m.modelVersionId()).hasToString(first));
        call(admin, post("/api/v1/model-versions/" + first + "/retire"), null, 409);

        String second = deploy(admin, approved(admin), nodes);
        jobs.report("tesis-spazia-" + second + "-c", nodes.get(0), "FAILED", "rolled_back");
        poller.poll();
        assertThat(state(admin, second)).isEqualTo("aborted");
        assertThat(jobs.job("tesis-spazia-" + second + "-r")).isEmpty();
        assertThat(jdbc.sql("SELECT status FROM model_deployment WHERE rollout_id = ?::uuid ORDER BY stage, status").param(second)
                .query(String.class).list()).containsExactly("rolled_back", "aborted", "aborted");
        assertThat(spaces.stream().flatMap(s -> deployments.activeModelsInSpace(s).stream())).hasSize(3)
                .allSatisfy(m -> assertThat(m.modelVersionId()).hasToString(first));
    }

    private String deploy(String token, String version, List<UUID> nodes) throws Exception {
        String body = "{\"model_version_id\":\"" + version + "\",\"operation\":\"deploy_model\",\"node_ids\":[\""
                + String.join("\",\"", nodes.stream().map(UUID::toString).toList()) + "\"]}";
        return json.readTree(call(token, post("/api/v1/model-deployments"), body, 202)).get(0).path("rollout_id").asString();
    }

    private String state(String token, String rollout) throws Exception {
        return json.readTree(call(token, get("/api/v1/model-rollouts/" + rollout), null, 200)).path("state").asString();
    }
}
