package pe.edu.pucp.tesis.spazia.notification.internal.approval;

import java.util.UUID;

/** Un envío masivo espera la decisión de un administrador (SPEC-026 §2.2, FE-34). */
public record SendApprovalRequested(UUID approvalId, UUID spaceId, String subjectKind, String title, int audienceCount) {
}
