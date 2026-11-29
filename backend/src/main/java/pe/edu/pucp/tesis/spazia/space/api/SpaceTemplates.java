package pe.edu.pucp.tesis.spazia.space.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Plantillas de espacio (SPEC-030, FE-27): perfil reutilizable que se copia al crear un espacio. booking y alerting leen la
 * política y las reglas del perfil por este puerto al aplicar una plantilla.
 */
public interface SpaceTemplates {

    /** Plantillas activas, por nombre. */
    List<TemplateView> listActive();

    /** Plantilla por identificador; vacío si no existe. */
    Optional<TemplateView> find(UUID templateId);

    /** Vista de la plantilla; {@code profileJson} sigue SpaceTemplateProfile del contrato. */
    record TemplateView(UUID templateId, String name, String templateKind, int version, boolean system, String profileJson) {
    }
}
