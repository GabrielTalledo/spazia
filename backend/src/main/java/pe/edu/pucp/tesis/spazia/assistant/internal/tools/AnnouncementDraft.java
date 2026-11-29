package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import java.util.LinkedHashMap;
import java.util.Map;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.FreeText;

/**
 * T-20: borrador de aviso a partir de una plantilla fija por tipo (SPEC-019 R1, FE-74). Es solo lectura: no publica, no envía ni
 * guarda un aviso; {@code sent} siempre es falso y la persona decide qué hacer con el texto.
 */
public final class AnnouncementDraft {

    /** El título pasa por el delimitado de texto libre; con sus etiquetas no debe exceder los 120 caracteres del contrato. */
    private static final int TITLE_CHARS = 120 - FreeText.OPEN.length() - FreeText.CLOSE.length();

    private record Template(String title, String opening) {
    }

    private static final Map<String, Template> TEMPLATES = Map.of(
            "info", new Template("Aviso: %s", "Queremos informarte sobre %s."),
            "closure", new Template("Cierre de %s", "Te avisamos del cierre temporal de %s."),
            "maintenance", new Template("Mantenimiento en %s", "Te avisamos que habrá trabajos de mantenimiento en %s."),
            "event", new Template("Evento en %s", "Te invitamos a la actividad que se realizará en %s."));

    private AnnouncementDraft() {
    }

    public static Map<String, Object> of(String kind, String topic, String spaceName) {
        Template template = TEMPLATES.get(kind);
        String name = FreeText.neutralize(spaceName);
        String title = template.title().formatted(name);
        String detail = FreeText.mask(FreeText.neutralize(topic)).strip();
        StringBuilder body = new StringBuilder("Hola:\n\n").append(template.opening().formatted(name));
        if (!detail.isEmpty()) {
            body.append("\n\nDetalle: ").append(detail);
        }
        body.append("\n\nGracias por tu atención.");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("title", title.substring(0, Math.min(title.length(), TITLE_CHARS)));
        out.put("body", body.toString());
        out.put("audience", "Personas usuarias de " + name);
        out.put("sent", false);
        return out;
    }
}
