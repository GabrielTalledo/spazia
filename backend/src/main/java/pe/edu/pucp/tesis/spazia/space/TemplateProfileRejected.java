package pe.edu.pucp.tesis.spazia.space;

/**
 * Un módulo que copia el perfil de una plantilla (SPEC-030 R6 y R7) lo rechaza con sus propias reglas: el alta del espacio se revierte
 * y responde 422 con {@code field}. Así la regla de cada dato vive en su módulo dueño y nunca llega como error interno.
 */
public class TemplateProfileRejected extends RuntimeException {

    private final String field;

    public TemplateProfileRejected(String field, String message) {
        super(message);
        this.field = field;
    }

    public String field() {
        return field;
    }
}
