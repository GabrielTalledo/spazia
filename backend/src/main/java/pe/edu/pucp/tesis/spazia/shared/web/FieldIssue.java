package pe.edu.pucp.tesis.spazia.shared.web;

/** Un campo inválido dentro de un Problem (RFC 9457, extensión errors del contrato). */
public record FieldIssue(String field, String message) {}
