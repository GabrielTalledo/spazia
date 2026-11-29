package pe.edu.pucp.tesis.spazia.shared.internal;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import pe.edu.pucp.tesis.spazia.shared.web.Problem;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Manejador global: todo error sale como Problem RFC 9457 sin trazas ni nombres de clases (R4, R8).
 * Un método no declarado en una ruta existente responde 404 [SUPUESTO de SPEC-005 §2.1].
 */
@RestControllerAdvice
class GlobalExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  private final ProblemFactory problems;

  GlobalExceptionHandler(ProblemFactory problems) {
    this.problems = problems;
  }

  @ExceptionHandler({NoResourceFoundException.class, HttpRequestMethodNotSupportedException.class})
  ResponseEntity<Problem> notFound(HttpServletRequest request) {
    return problems.response(request, 404, null);
  }

  @ExceptionHandler({
    HttpMessageNotReadableException.class,
    MissingServletRequestParameterException.class,
    MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<Problem> badRequest(HttpServletRequest request) {
    return problems.response(request, 400, null);
  }

  /** Un Content-Type ajeno es un error del cliente en cualquier ruta con cuerpo, no una falla del servidor. */
  @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
  ResponseEntity<Problem> unsupportedMediaType(HttpServletRequest request) {
    return problems.response(request, 415, null);
  }

  @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
  ResponseEntity<Problem> notAcceptable(HttpServletRequest request) {
    return problems.response(request, 406, null);
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<Problem> unexpected(HttpServletRequest request, Exception ex) {
    // Se registra el patrón de la ruta y no la URL: esta puede llevar credenciales de un solo uso.
    LOG.error(
        "Error no controlado en {} {}",
        request.getMethod(),
        request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE),
        ex);
    return problems.response(request, 500, null);
  }
}
