package pe.edu.pucp.tesis.spazia.space.internal;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Procesamiento asíncrono de fotos confirmadas (D-22, ADR-0013): un solo trabajador genera miniatura y variante media sin EXIF y borra
 * el original. El trabajo pendiente se reconstruye desde la base (fotos en {@code processing}) al arrancar y cada 30 s, así que
 * destruir la instancia a mitad no pierde fotos (INV-13); la misma barrida descarta las subidas que vencieron sin confirmar.
 */
@Component
class PhotoProcessor {

    private static final Logger LOG = LoggerFactory.getLogger(PhotoProcessor.class);

    private final PhotoStore photos;
    private final PhotoStorage storage;
    private final TransactionTemplate tx;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "photo-processor");
        t.setDaemon(true);
        return t;
    });
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();

    PhotoProcessor(PhotoStore photos, PhotoStorage storage, TransactionTemplate tx) {
        this.photos = photos;
        this.storage = storage;
        this.tx = tx;
    }

    /** Encola una foto confirmada; ignora la que ya está en la cola. */
    void enqueue(UUID photoId) {
        if (inFlight.add(photoId)) {
            worker.execute(() -> {
                try {
                    process(photoId);
                } finally {
                    inFlight.remove(photoId);
                }
            });
        }
    }

    /** Procesa una foto de forma síncrona; las pruebas y el trabajador comparten esta ruta. */
    void process(UUID photoId) {
        PhotoStore.Row row = photos.findAny(photoId).filter(r -> "processing".equals(r.status())).orElse(null);
        if (row == null) {
            return;
        }
        String base = CloudFrontPhotoSigner.MEDIA_PREFIX + row.spaceId() + "/" + row.photoId() + "/";
        try {
            ImageProcessor.Variants v = ImageProcessor.process(storage.read(row.objectKey()));
            storage.write(base + "thumb.jpg", v.thumb());
            storage.write(base + "medium.jpg", v.medium());
            String original = row.objectKey();
            tx.executeWithoutResult(s -> photos.markReady(photoId, v.width(), v.height(), base + "thumb.jpg", base + "medium.jpg"));
            storage.delete(original);
        } catch (IOException | RuntimeException e) {
            LOG.warn("No se pudo procesar la foto {}: {}", photoId, e.getClass().getSimpleName());
            tx.executeWithoutResult(s -> photos.markFailed(photoId));
            storage.delete(row.objectKey());
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    void sweep() {
        try {
            photos.processingIds().forEach(this::enqueue);
            for (PhotoStore.Row expired : photos.expiredPending()) {
                storage.delete(expired.objectKey());
                tx.executeWithoutResult(s -> photos.delete(expired.photoId()));
            }
        } catch (RuntimeException e) {
            // Sin esquema aún (migraciones desactivadas) o base caída: la barrida no debe tumbar el arranque; reintenta a los 30 s.
            LOG.warn("Barrida de fotos omitida: {}", e.getClass().getSimpleName());
        }
    }
}
