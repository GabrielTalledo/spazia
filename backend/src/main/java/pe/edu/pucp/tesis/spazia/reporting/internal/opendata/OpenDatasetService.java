package pe.edu.pucp.tesis.spazia.reporting.internal.opendata;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Ciclo de un conjunto de datos abiertos (FE-90, SPEC-030 R17): borrador, publicado y retirado, solo sobre espacios con datos
 * públicos y una sola granularidad por espacio y tipo (ADR-0029); cada cambio queda en la auditoría (INV-05).
 */
@Component
class OpenDatasetService {

    /** Cambios pedidos; un campo nulo no se toca ({@code to} solo si {@code toSent}). */
    record Change(String title, String description, List<String> variables, List<UUID> spaceIds, Integer kMin,
                  boolean toSent, java.time.LocalDate to, String status) {
    }

    /** Rechazo de negocio: la transacción se deshace y el controlador lo convierte en {@code Problem}. */
    static final class Rejected extends RuntimeException {

        final transient List<FieldIssue> issues;
        final int status;
        final String code;

        private Rejected(int status, String code, List<FieldIssue> issues) {
            this.status = status;
            this.code = code;
            this.issues = issues;
        }

        static Rejected unprocessable(String field, String message) {
            return new Rejected(422, null, List.of(new FieldIssue(field, message)));
        }
    }

    private final OpenDatasetStore store;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    OpenDatasetService(OpenDatasetStore store, TransactionTemplate tx, ApplicationEventPublisher events, Clock clock) {
        this.store = store;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
    }

    OpenDatasetStore.Dataset create(OpenDatasetStore.Dataset draft, UUID actor) {
        return tx.execute(s -> {
            store.lock();
            if (store.slugTaken(draft.slug())) {
                throw new Rejected(409, "dataset_slug_taken", null);
            }
            validate(draft);
            store.insert(draft, clock.instant());
            audit("open_dataset.created", draft, actor);
            return draft;
        });
    }

    OpenDatasetStore.Dataset update(UUID id, Change change, UUID actor) {
        return tx.execute(s -> {
            store.lock();
            OpenDatasetStore.Dataset current = store.find(id).orElseThrow(() -> new Rejected(404, null, null));
            String status = transition(current.status(), change.status());
            boolean publishing = "published".equals(status) && !status.equals(current.status());
            Instant now = clock.instant();
            OpenDatasetStore.Dataset next = merge(current, change, status, publishing ? now : current.publishedAt());
            // Retirar nunca se bloquea, aunque un espacio haya dejado de exponer datos.
            if (!"withdrawn".equals(status)) {
                validate(next);
            }
            store.update(next, publishing ? actor : null, now);
            audit(publishing ? "open_dataset.published"
                    : status.equals(current.status()) ? "open_dataset.updated" : "open_dataset.withdrawn", next, actor);
            return next;
        });
    }

    /** Admitidas: borrador a publicado y publicado a retirado; un conjunto retirado no se republica [SUPUESTO]. */
    private static String transition(String from, String to) {
        if (to == null) {
            return from;
        }
        boolean allowed = ("draft".equals(from) && "published".equals(to))
                || ("published".equals(from) && "withdrawn".equals(to));
        if (!allowed) {
            throw new Rejected(409, "dataset_transition_invalid", null);
        }
        return to;
    }

    private static OpenDatasetStore.Dataset merge(OpenDatasetStore.Dataset d, Change c, String status, Instant publishedAt) {
        return new OpenDatasetStore.Dataset(d.id(), d.slug(), c.title() == null ? d.title() : c.title(),
                c.description() == null ? d.description() : c.description(), d.kind(), d.granularity(),
                c.variables() == null ? d.variables() : c.variables(), c.spaceIds() == null ? d.spaceIds() : c.spaceIds(),
                c.kMin() == null ? d.kMin() : c.kMin(), d.from(), c.toSent() ? c.to() : d.to(), status, publishedAt);
    }

    private void validate(OpenDatasetStore.Dataset d) {
        if (d.to() != null && d.to().isBefore(d.from())) {
            throw Rejected.unprocessable("to", "La fecha final no puede ser anterior a la inicial.");
        }
        boolean environment = "environment".equals(d.kind());
        if (environment && (d.variables().isEmpty() || !d.variables().stream().allMatch(store::knownVariable))) {
            throw Rejected.unprocessable("variables", "Elige al menos una variable ambiental del catálogo.");
        }
        if (!environment && !d.variables().isEmpty()) {
            throw Rejected.unprocessable("variables", "Un conjunto de aforo no lleva variables.");
        }
        if (!d.spaceIds().stream().allMatch(store::publicSpace)) {
            throw Rejected.unprocessable("space_ids", "Todos los espacios deben tener activados los datos públicos.");
        }
        if (store.publishedWithOtherGranularity(d)) {
            throw Rejected.unprocessable("granularity",
                    "Uno de los espacios ya se publica con otro nivel de detalle para este tipo de datos.");
        }
    }

    private void audit(String action, OpenDatasetStore.Dataset d, UUID actor) {
        events.publishEvent(new AuditRequested(action, "open_dataset", d.id(), null, actor,
                Map.of("slug", d.slug(), "status", d.status(), "k_min", d.kMin())));
    }
}
