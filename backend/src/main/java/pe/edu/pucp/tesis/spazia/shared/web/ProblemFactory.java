package pe.edu.pucp.tesis.spazia.shared.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Construye y escribe errores RFC 9457 con correlation_id y título en español (R8, RNF-20).
 * Los títulos son los de los componentes de respuesta del contrato; nunca lleva trazas.
 */
@Component
public class ProblemFactory {

  /** Atributo de la petición donde el filtro de correlación deja el identificador. */
  public static final String CORRELATION_ATTRIBUTE = "spazia.correlation_id";

  private final JsonMapper mapper;

  public ProblemFactory(JsonMapper mapper) {
    this.mapper = mapper;
  }

  public Problem build(HttpServletRequest request, int status, List<FieldIssue> errors) {
    return build(request, status, null, errors);
  }

  /** Con {@code code}: motivo estable del contrato (p. ej. {@code totp_required}) para que la interfaz muestre un mensaje claro. */
  public Problem build(HttpServletRequest request, int status, String code, List<FieldIssue> errors) {
    Object id = request.getAttribute(CORRELATION_ATTRIBUTE);
    return new Problem(
        "about:blank",
        titleFor(status),
        status,
        null,
        code,
        id == null ? "unknown" : id.toString(),
        errors == null || errors.isEmpty() ? null : errors);
  }

  public ResponseEntity<Problem> response(
      HttpServletRequest request, int status, String code, List<FieldIssue> errors) {
    return ResponseEntity.status(status)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(build(request, status, code, errors));
  }

  public ResponseEntity<Problem> response(
      HttpServletRequest request, int status, List<FieldIssue> errors) {
    return ResponseEntity.status(status)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(build(request, status, errors));
  }

  /** Escribe el Problem directamente; lo usan los filtros, que responden antes de despachar. */
  public void write(
      HttpServletRequest request,
      HttpServletResponse response,
      int status,
      List<FieldIssue> errors)
      throws IOException {
    write(request, response, status, null, errors);
  }

  /** Igual que la anterior, con el {@code code} estable del contrato. */
  public void write(
      HttpServletRequest request,
      HttpServletResponse response,
      int status,
      String code,
      List<FieldIssue> errors)
      throws IOException {
    response.setStatus(status);
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response.setCharacterEncoding("UTF-8");
    response.getOutputStream().write(mapper.writeValueAsBytes(build(request, status, code, errors)));
  }

  static String titleFor(int status) {
    return switch (status) {
      case 400 -> "Los datos enviados no son válidos";
      case 401 -> "Inicia sesión para continuar";
      case 403 -> "No tienes permiso para esta acción";
      case 404 -> "No encontramos lo que buscas";
      case 406 -> "No podemos responder en el formato solicitado";
      case 409 -> "La acción entra en conflicto con el estado actual";
      case 415 -> "El formato del contenido enviado no es compatible";
      case 422 -> "Los datos no son aceptables";
      case 429 -> "Has superado el límite de solicitudes; intenta más tarde";
      default -> "Ocurrió un error inesperado. Inténtalo de nuevo";
    };
  }
}
