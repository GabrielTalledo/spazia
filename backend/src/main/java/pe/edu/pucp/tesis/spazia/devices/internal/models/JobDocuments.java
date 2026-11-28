package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Documento del trabajo {@code job-document.v1} (SPEC-023 R8, D-07): solo metadatos, con los bytes firmados del manifiesto y el marcador
 * que <i>Jobs</i> reemplaza por una URL prefirmada cuando el nodo pide el documento. La plataforma nunca genera ni guarda esa URL.
 */
@Component
class JobDocuments {

    private final ArtifactStore artifacts;
    private final JsonMapper json;

    JobDocuments(ArtifactStore artifacts, JsonMapper json) {
        this.artifacts = artifacts;
        this.json = json;
    }

    String document(String operation, int stage, ReleaseStore.Release release) {
        JsonNode manifest = json.readTree(new String(release.manifest(), StandardCharsets.UTF_8));
        Map<String, Object> artifact = new LinkedHashMap<>();
        for (String field : new String[] {"kind", "name", "version", "size_bytes", "sha256", "min_agent_version", "format", "target",
                "counter"}) {
            artifact.put(field, manifest.get(field));
        }
        artifact.put("signature", Base64.getEncoder().encodeToString(release.signature()));
        artifact.put("manifest", Base64.getEncoder().encodeToString(release.manifest()));
        artifact.put("url", "${aws:iot:s3-presigned-url:" + artifacts.objectUrl(release.artifactKey()) + "}");
        return json.writeValueAsString(Map.of("v", 1, "operation", operation, "stage", stage, "artifact", artifact));
    }
}
