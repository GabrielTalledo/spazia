package pe.edu.pucp.tesis.spazia.notification.internal.approval;

import java.time.Clock;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.notification.internal.Broadcasts;

/** Avisa en la plataforma a los administradores de cada solicitud de envío masivo (FE-34). */
@Component
class ApprovalNotifier {

    private final Broadcasts broadcasts;
    private final Clock clock;

    ApprovalNotifier(Broadcasts broadcasts, Clock clock) {
        this.broadcasts = broadcasts;
        this.clock = clock;
    }

    @ApplicationModuleListener
    void onRequested(SendApprovalRequested e) {
        broadcasts.platform(new Broadcasts.Content(e.spaceId(), "send_approval", e.approvalId(), "notice_published",
                "Envío masivo por aprobar",
                "«" + e.title() + "» llegaría a " + e.audienceCount() + " personas y espera tu decisión.", "/notices"),
                broadcasts.activeAdmins(), clock.instant());
    }
}
