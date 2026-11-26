package pe.edu.pucp.tesis.spazia.shared.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Cuerpo RFC 9457 igual al esquema Problem del contrato OpenAPI (R8). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Problem(
    String type,
    String title,
    int status,
    String detail,
    String code,
    @JsonProperty("correlation_id") String correlationId,
    List<FieldIssue> errors) {}
