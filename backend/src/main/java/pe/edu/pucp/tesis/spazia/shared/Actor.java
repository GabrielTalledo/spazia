package pe.edu.pucp.tesis.spazia.shared;

import java.util.UUID;

/** Persona autenticada de la petición en curso (INV-05): su identificador y su rol ({@code user}, {@code operator} o {@code admin}). */
public record Actor(UUID userId, String role) {
}
