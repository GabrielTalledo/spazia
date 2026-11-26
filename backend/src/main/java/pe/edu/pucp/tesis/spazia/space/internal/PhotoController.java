package pe.edu.pucp.tesis.spazia.space.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.Problem;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * FE-105 (D-22, ADR-0013): fotos del espacio en dos pasos. {@code createPhotoUpload} valida tipo y tamaño y entrega una URL
 * prefirmada corta; {@code confirmPhotoUpload} comprueba el objeto subido (tamaño, firma y píxeles) y encola el procesamiento. La
 * galería muestra solo fotos listas al público; las URL de entrega son firmadas y vencen (INV-07: solo fotos subidas por personas).
 */
@RestController
class PhotoController {

    static final int MAX_PHOTOS = 12;
    static final long MAX_BYTES = 10L * 1024 * 1024;
    private static final Duration UPLOAD_TTL = Duration.ofMinutes(5);
    private static final Duration URL_TTL = Duration.ofHours(1);
    private static final Set<String> READ = Set.of("user", "operator", "admin");
    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final Set<String> TYPES = Set.of("image/jpeg", "image/png");

    private final PhotoStore photos;
    private final PhotoStorage storage;
    private final PhotoProcessor processor;
    private final SpaceCaller caller;
    private final ProblemFactory problems;
    private final AuditTrail audit;

    PhotoController(PhotoStore photos, PhotoStorage storage, PhotoProcessor processor, SpaceCaller caller, ProblemFactory problems,
                    AuditTrail audit) {
        this.photos = photos;
        this.storage = storage;
        this.processor = processor;
        this.caller = caller;
        this.problems = problems;
        this.audit = audit;
    }

    @GetMapping("/api/v1/spaces/{space_id}/photos")
    @Transactional(readOnly = true)
    ResponseEntity<?> list(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, READ, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        boolean staff = STAFF.contains(caller.role());
        return ResponseEntity.ok(photos.list(spaceId, !staff).stream().map(this::view).toList());
    }

    @PostMapping("/api/v1/spaces/{space_id}/photo-uploads")
    @Transactional
    ResponseEntity<?> createUpload(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (body == null || !body.path("content_type").isString() || !body.path("size_bytes").isInt()
                || !body.path("alt_text").isString() || body.get("alt_text").asString().isBlank()
                || body.get("alt_text").asString().length() > 200) {
            return problems.response(request, 400, List.of(new FieldIssue("body",
                    "Indica el tipo, el tamaño en bytes y un texto alternativo de hasta 200 caracteres.")));
        }
        String type = body.get("content_type").asString();
        long size = body.get("size_bytes").asLong();
        if (!TYPES.contains(type)) {
            return problems.response(request, 422, List.of(new FieldIssue("content_type", "Solo se admiten fotos JPEG o PNG.")));
        }
        if (size < 1 || size > MAX_BYTES) {
            return problems.response(request, 422, List.of(new FieldIssue("size_bytes", "La foto debe pesar hasta 10 MiB.")));
        }
        photos.lockSpace(spaceId);
        if (photos.countActive(spaceId) >= MAX_PHOTOS) {
            return problems.response(request, 409, List.of(new FieldIssue("space_id",
                    "La galería ya tiene " + MAX_PHOTOS + " fotos; quita alguna para subir otra.")));
        }
        UUID photoId = UUID.randomUUID();
        Instant expires = Instant.now().plus(UPLOAD_TTL);
        String key = "incoming/" + spaceId + "/" + photoId;
        photos.insertPending(photoId, spaceId, photos.nextPosition(spaceId), key, type, size, body.get("alt_text").asString().strip(),
                expires);
        PhotoStorage.Upload upload = storage.presignPut(key, type, size, UPLOAD_TTL);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("space_photo_id", photoId);
        out.put("upload_url", upload.url());
        out.put("upload_headers", upload.headers());
        out.put("expires_at", expires);
        return ResponseEntity.status(201).body(out);
    }

    @PostMapping("/api/v1/spaces/{space_id}/photos/{space_photo_id}/confirm")
    @Transactional
    ResponseEntity<?> confirm(@PathVariable("space_id") UUID spaceId, @PathVariable("space_photo_id") UUID photoId,
                              HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        PhotoStore.Row row = photos.find(spaceId, photoId).orElse(null);
        if (row == null) {
            return problems.response(request, 404, null);
        }
        if (!"pending".equals(row.status()) || row.uploadExpiresAt().isBefore(Instant.now())) {
            return problems.response(request, 409, List.of(new FieldIssue("space_photo_id",
                    "La subida ya se confirmó o venció; pide una nueva.")));
        }
        Optional<Long> actual = storage.size(row.objectKey());
        if (actual.isEmpty()) {
            return problems.response(request, 409, List.of(new FieldIssue("space_photo_id",
                    "Todavía no llegó el archivo; súbelo con la URL recibida y confirma otra vez.")));
        }
        String reason = inspect(row, actual.get());
        if (reason != null) {
            storage.delete(row.objectKey());
            photos.delete(photoId);
            return problems.response(request, 422, List.of(new FieldIssue("file", reason)));
        }
        photos.markProcessing(photoId);
        audit.user("photo.confirm", "space_photo", photoId, spaceId, caller.userId(), Map.of("size_bytes", actual.get()));
        afterCommit(() -> processor.enqueue(photoId));
        return ResponseEntity.accepted().contentType(MediaType.APPLICATION_JSON).body(view(photos.find(spaceId, photoId).orElseThrow()));
    }

    @DeleteMapping("/api/v1/spaces/{space_id}/photos/{space_photo_id}")
    @Transactional
    ResponseEntity<?> delete(@PathVariable("space_id") UUID spaceId, @PathVariable("space_photo_id") UUID photoId,
                             HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        PhotoStore.Row row = photos.find(spaceId, photoId).orElse(null);
        if (row == null) {
            return problems.response(request, 404, null);
        }
        photos.delete(photoId);
        audit.user("photo.delete", "space_photo", photoId, spaceId, caller.userId(), Map.of());
        afterCommit(() -> {
            for (String key : new String[] {row.objectKey(), row.thumbKey(), row.mediumKey()}) {
                if (key != null) {
                    storage.delete(key);
                }
            }
        });
        return ResponseEntity.noContent().build();
    }

    /** {@code uploadPhoto} (multiparte, contrato 1.4.0) quedó obsoleta: responde 410 y remite a la subida en dos pasos. */
    @PostMapping("/api/v1/spaces/{space_id}/photos")
    ResponseEntity<Problem> legacyUpload(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, STAFF, request);
        if (denied.isPresent()) {
            return ResponseEntity.status(denied.get().getStatusCode()).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body((Problem) denied.get().getBody());
        }
        Problem base = problems.build(request, 410, null);
        return ResponseEntity.status(410).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(new Problem(base.type(),
                "Esta forma de subir fotos ya no está disponible", 410,
                "Pide la subida con photo-uploads y confirma la foto cuando termine.", base.correlationId(), null));
    }

    /** Tamaño y firma del formato iguales a lo declarado y píxeles dentro del tope; el motivo del rechazo, o nulo (422). */
    private String inspect(PhotoStore.Row row, long actualSize) {
        if (actualSize != row.sizeBytes()) {
            return "El archivo no pesa lo que se declaró.";
        }
        byte[] data = storage.read(row.objectKey());
        if (!ImageProcessor.signatureMatches(data, row.contentType())) {
            return "El contenido del archivo no corresponde al tipo declarado.";
        }
        try {
            ImageProcessor.Header h = ImageProcessor.header(data);
            if ((long) h.width() * h.height() > ImageProcessor.MAX_PIXELS) {
                return "La imagen es demasiado grande en píxeles.";
            }
        } catch (IOException e) {
            return "No se pudo leer la imagen.";
        }
        return null;
    }

    private Map<String, Object> view(PhotoStore.Row r) {
        boolean ready = "ready".equals(r.status());
        Instant expires = Instant.now().plus(URL_TTL);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("space_photo_id", r.photoId());
        m.put("position", r.position());
        m.put("alt_text", r.altText());
        m.put("status", r.status());
        m.put("thumb_url", ready ? storage.signedUrl(r.thumbKey(), expires) : null);
        m.put("medium_url", ready ? storage.signedUrl(r.mediumKey(), expires) : null);
        m.put("url_expires_at", ready ? expires : null);
        return m;
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
