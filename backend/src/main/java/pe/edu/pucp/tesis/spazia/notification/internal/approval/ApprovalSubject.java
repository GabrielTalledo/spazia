package pe.edu.pucp.tesis.spazia.notification.internal.approval;

import java.time.Instant;
import java.util.UUID;

/** Lo que puede quedar a la espera de aprobación (FE-34): un aviso o una edición del boletín. */
public interface ApprovalSubject {

    /** {@code notice} o {@code newsletter_issue}, como en {@code send_approval.subject_kind}. */
    String kind();

    String title(UUID subjectId);

    /** Envía con la audiencia recalculada ahora; devuelve a cuántas personas. */
    int dispatch(UUID spaceId, UUID subjectId, Instant now);

    /** Deja el sujeto sin envío; {@code outcome} es {@code rejected}, {@code expired} o {@code cancelled}. */
    void discard(UUID spaceId, UUID subjectId, String outcome, String reason);
}
