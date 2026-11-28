package pe.edu.pucp.tesis.spazia.notification.internal.email;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Compone el correo de cada plantilla con escape HTML obligatorio de toda variable (SPEC-021 §2.2, R17). */
public interface EmailComposer {

    /**
     * Claves del modelo: {@code title}, {@code rows} (pares etiqueta y valor), {@code paragraphs} (lista de textos) y {@code path}
     * (ruta relativa de la acción).
     */
    ComposedEmail compose(EmailKind kind, String templateCode, Locale locale, Map<String, Object> model, Optional<String> unsubscribeToken);

    record ComposedEmail(String subject, String html, String text, Map<String, String> headers) {
    }
}
