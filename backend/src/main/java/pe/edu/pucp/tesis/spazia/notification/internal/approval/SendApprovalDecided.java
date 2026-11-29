package pe.edu.pucp.tesis.spazia.notification.internal.approval;

import java.util.UUID;

/** La solicitud quedó aprobada, rechazada o vencida (SPEC-026 §2.2, FE-34). */
public record SendApprovalDecided(UUID approvalId, String status) {
}
