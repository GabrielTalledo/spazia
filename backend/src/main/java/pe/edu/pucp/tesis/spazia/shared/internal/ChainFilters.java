package pe.edu.pucp.tesis.spazia.shared.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import pe.edu.pucp.tesis.spazia.shared.SessionResolver;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Filtros de la cadena web en el orden de SPEC-005 §2.2: lo barato y sin estado primero, y nada se
 * despacha sin pasar la defensa. Cada fábrica devuelve un filtro independiente.
 */
final class ChainFilters {

  private static final Set<String> STATE_CHANGING = Set.of("POST", "PUT", "PATCH", "DELETE");
  private static final Pattern TRACEPARENT =
      Pattern.compile("^[0-9a-f]{2}-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}$");
  private static final SecureRandom RANDOM = new SecureRandom();
  /** Motivo 401 del contrato cuando falta la credencial propia: no hay firma que validar. */
  private static final String MISSING_OWN_CREDENTIAL = "invalid_signature";

  private ChainFilters() {}

  /** Paso 1: cabeceras de seguridad de SPEC-003 §2.6 y no-store en /api y /auth. */
  static OncePerRequestFilter securityHeaders() {
    return new SecurityHeadersFilter();
  }

  /** Paso 2: correlation_id del traceparent válido o uno nuevo; también va al registro. */
  static OncePerRequestFilter correlation() {
    return new CorrelationFilter();
  }

  /** Paso 3: cabecera secreta de origen de la CDN (SPEC-003 R16); apagada por propiedad. */
  static OncePerRequestFilter originSecret(SecurityProperties props, ProblemFactory problems) {
    return new OriginSecretFilter(props, problems);
  }

  /** Paso 4: Origin y token anti-CSRF en métodos que cambian estado (R5, SPEC-003 R9). */
  static OncePerRequestFilter csrf(
      SecurityProperties props, ContractRegistry registry, ProblemFactory problems) {
    return new CsrfFilter(props, registry, problems);
  }

  /** Pasos 5 y 6: 401 sin sesión o sin credencial propia (R7, INV-05); luego 400 por parámetros (R6). */
  static OncePerRequestFilter contract(ContractRegistry registry, ProblemFactory problems) {
    return new ContractFilter(registry, problems);
  }

  private static final class SecurityHeadersFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(
        HttpServletRequest req, HttpServletResponse res, FilterChain chain)
        throws ServletException, IOException {
      res.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
      res.setHeader(
          "Content-Security-Policy",
          "default-src 'self'; script-src 'self'; style-src 'self'; "
              + "img-src 'self' data: blob:; connect-src 'self'; font-src 'self'; "
              + "frame-ancestors 'none'; base-uri 'none'; form-action 'self'; object-src 'none'");
      res.setHeader("X-Content-Type-Options", "nosniff");
      res.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
      res.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=(self)");
      res.setHeader("Cross-Origin-Opener-Policy", "same-origin");
      res.setHeader("Cross-Origin-Resource-Policy", "same-origin");
      String uri = req.getRequestURI();
      if (uri.startsWith("/api/") || uri.startsWith("/auth/")) {
        res.setHeader("Cache-Control", "no-store");
      }
      chain.doFilter(req, res);
    }
  }

  private static final class CorrelationFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(
        HttpServletRequest req, HttpServletResponse res, FilterChain chain)
        throws ServletException, IOException {
      String id = fromTraceparent(req.getHeader("traceparent"));
      if (id == null) {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        id = HexFormat.of().formatHex(bytes);
      }
      req.setAttribute(ProblemFactory.CORRELATION_ATTRIBUTE, id);
      res.setHeader("X-Correlation-Id", id);
      MDC.put("correlation_id", id);
      try {
        chain.doFilter(req, res);
      } finally {
        MDC.remove("correlation_id");
      }
    }

    private static String fromTraceparent(String header) {
      if (header == null) {
        return null;
      }
      Matcher m = TRACEPARENT.matcher(header.trim());
      if (!m.matches() || m.group(1).chars().allMatch(c -> c == '0')) {
        return null;
      }
      return m.group(1);
    }
  }

  private static final class OriginSecretFilter extends OncePerRequestFilter {
    private final SecurityProperties props;
    private final ProblemFactory problems;

    OriginSecretFilter(SecurityProperties props, ProblemFactory problems) {
      this.props = props;
      this.problems = problems;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest req, HttpServletResponse res, FilterChain chain)
        throws ServletException, IOException {
      if (props.originSecretEnabled()) {
        String given = req.getHeader("X-Origin-Verify");
        if (!matches(given, props.originSecret()) && !matches(given, props.originSecretPrevious())) {
          problems.write(req, res, 403, null);
          return;
        }
      }
      chain.doFilter(req, res);
    }

    private static boolean matches(String given, String expected) {
      return given != null
          && expected != null
          && !expected.isBlank()
          && MessageDigest.isEqual(
              given.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8));
    }
  }

  private static final class CsrfFilter extends OncePerRequestFilter {
    private final SecurityProperties props;
    private final ContractRegistry registry;
    private final ProblemFactory problems;

    CsrfFilter(SecurityProperties props, ContractRegistry registry, ProblemFactory problems) {
      this.props = props;
      this.registry = registry;
      this.problems = problems;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest req, HttpServletResponse res, FilterChain chain)
        throws ServletException, IOException {
      // Sin cookies no hay credencial ambiental que falsificar: la operación con credencial propia queda fuera.
      boolean ownCredential =
          !carriesSessionCookie(req)
              && registry
                  .match(req.getMethod(), req.getRequestURI())
                  .map(ContractRegistry.Operation::ownCredential)
                  .orElse(false);
      if (STATE_CHANGING.contains(req.getMethod()) && !ownCredential) {
        String origin = req.getHeader("Origin");
        String token = req.getHeader("X-CSRF-Token");
        // TODO(SPEC-003): comparar el token con el de la sesión cuando exista (tarea 5).
        if (origin == null
            || !origin.equals(props.allowedOrigin())
            || token == null
            || token.isBlank()) {
          problems.write(req, res, 403, null);
          return;
        }
      }
      chain.doFilter(req, res);
    }
  }

  /** La exención de CSRF solo vale sin cookie de sesión: con ella el navegador podría ser usado por un tercero. */
  private static boolean carriesSessionCookie(HttpServletRequest req) {
    Cookie[] cookies = req.getCookies();
    return cookies != null
        && Arrays.stream(cookies).anyMatch(c -> SessionResolver.COOKIE.equals(c.getName()));
  }

  private static final class ContractFilter extends OncePerRequestFilter {
    private final ContractRegistry registry;
    private final ProblemFactory problems;

    ContractFilter(ContractRegistry registry, ProblemFactory problems) {
      this.registry = registry;
      this.problems = problems;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest req, HttpServletResponse res, FilterChain chain)
        throws ServletException, IOException {
      var found = registry.match(req.getMethod(), req.getRequestURI());
      if (found.isPresent()) {
        var op = found.get();
        if (!op.anonymous() && !hasSession()) {
          problems.write(req, res, 401, null);
          return;
        }
        // Sin credencial nunca se responde 400: se rechaza antes de validar la petición (SPEC-021 R14).
        if (op.credentialParam() != null
            && !hasQueryValue(req.getQueryString(), op.credentialParam())) {
          problems.write(req, res, 401, MISSING_OWN_CREDENTIAL, null);
          return;
        }
        // El proveedor OIDC añade parámetros propios (scope, authuser, prompt) al retorno; el controlador solo usa code y state.
        List<FieldIssue> issues =
            "/auth/callback".equals(req.getRequestURI())
                ? List.of()
                : invalidParams(req.getQueryString(), op.queryParams());
        if (!issues.isEmpty()) {
          problems.write(req, res, 400, issues);
          return;
        }
      }
      chain.doFilter(req, res);
    }

    private static List<FieldIssue> invalidParams(String query, Set<String> allowed) {
      List<FieldIssue> issues = new ArrayList<>();
      if (query == null) {
        return issues;
      }
      for (String pair : query.split("&")) {
        if (pair.isEmpty()) {
          continue;
        }
        String raw = pair.split("=", 2)[0];
        String name;
        try {
          name = URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
          issues.add(new FieldIssue(raw, "Este parámetro no tiene un formato válido."));
          continue;
        }
        if (!allowed.contains(name)) {
          issues.add(new FieldIssue(name, "Este parámetro no es válido para esta consulta."));
        }
      }
      return issues;
    }

    /** Presencia en la consulta, sin leer el cuerpo; un valor vacío no es una credencial. */
    private static boolean hasQueryValue(String query, String name) {
      return query != null
          && Arrays.stream(query.split("&"))
              .map(pair -> pair.split("=", 2))
              .anyMatch(p -> p.length == 2 && !p[1].isEmpty() && name.equals(p[0]));
    }

    private static boolean hasSession() {
      Authentication auth = SecurityContextHolder.getContext().getAuthentication();
      return auth != null
          && auth.isAuthenticated()
          && !(auth instanceof AnonymousAuthenticationToken);
    }
  }
}
