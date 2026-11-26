package pe.edu.pucp.tesis.spazia.shared;

/**
 * Garantía de la sesión para acciones sensibles (DLT-028, SPEC-003): {@code identity} la implementa y otros módulos la consultan sin
 * leer sus tablas. En F1 «TOTP reciente» es la verificación de segundo factor de la sesión; la ventana de 10 minutos llega en F2.
 */
public interface SessionAssurance {

    /** Verdadero si la sesión vigente del identificador opaco tiene el segundo factor verificado; falla cerrado. */
    boolean totpRecent(String sessionToken);
}
