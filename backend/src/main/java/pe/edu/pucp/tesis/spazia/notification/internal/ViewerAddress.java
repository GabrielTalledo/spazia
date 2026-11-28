package pe.edu.pucp.tesis.spazia.notification.internal;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Dirección del visitante para el límite por IP de la baja (SPEC-021 R14). Detrás de CloudFront, {@code getRemoteAddr} es el borde y
 * todos compartirían la cuota; por eso se usa {@code CloudFront-Viewer-Address} ({@code ip:puerto}), pero solo si se confía en el
 * origen: sin esa confianza la cabecera la podría escribir cualquiera para eludir el límite.
 */
final class ViewerAddress {

    static final String HEADER = "CloudFront-Viewer-Address";

    private ViewerAddress() {
    }

    static String of(HttpServletRequest request, boolean trusted) {
        String viewer = trusted ? request.getHeader(HEADER) : null;
        if (viewer == null || viewer.isBlank() || viewer.length() > 64) {
            return String.valueOf(request.getRemoteAddr());
        }
        // El puerto de origen cambia en cada conexión: se quita para agrupar por IP (IPv4 o IPv6, con o sin corchetes).
        int colon = viewer.lastIndexOf(':');
        return (colon > 0 ? viewer.substring(0, colon) : viewer).replace("[", "").replace("]", "").strip();
    }
}
