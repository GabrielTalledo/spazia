package pe.edu.pucp.tesis.spazia.space.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Plantillas de espacio (SPEC-030 §2.2, FE-81): perfil reutilizable que se copia al crear un espacio. Los demás módulos no leen la
 * plantilla viva: reciben la copia en {@code SpaceCreatedFromTemplate}, así editarla no cambia espacios ya creados.
 */
public interface SpaceTemplates {

    /** Plantillas activas, por nombre. */
    List<TemplateView> listActive();

    /** Plantilla por identificador; vacío si no existe. */
    Optional<TemplateView> find(UUID templateId);

    /** Vista de la plantilla; {@code profileJson} sigue SpaceTemplateProfile del contrato y {@code status} es active o archived. */
    record TemplateView(UUID templateId, String name, String templateKind, int version, boolean system, String status,
                        String profileJson) {
    }
}
