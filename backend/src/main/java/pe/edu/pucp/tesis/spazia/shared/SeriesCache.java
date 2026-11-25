package pe.edu.pucp.tesis.spazia.shared;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Caché en proceso de series ya serializadas (OC-02): una entrada por espacio, variable, granularidad y rango. La ingesta invalida las
 * entradas del espacio tras confirmar su transacción; el vencimiento de 60 s acota el desfase entre réplicas, que no se avisan entre sí.
 */
@Component
public class SeriesCache {

    /** Respuesta lista para enviar con su validador. */
    public record Entry(String body, String etag) {
    }

    private record Key(UUID space, String detail) {
    }

    private final Cache<Key, Entry> cache = Caffeine.newBuilder().maximumSize(5_000).expireAfterWrite(Duration.ofSeconds(60)).build();

    public Entry get(UUID space, String detail, Supplier<Entry> loader) {
        return cache.get(new Key(space, detail), k -> loader.get());
    }

    /** Descarta las series del espacio; dentro de una transacción espera a su confirmación para no recargar datos viejos. */
    public void invalidate(UUID space) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    drop(space);
                }
            });
        } else {
            drop(space);
        }
    }

    private void drop(UUID space) {
        cache.asMap().keySet().removeIf(k -> k.space().equals(space));
    }
}
