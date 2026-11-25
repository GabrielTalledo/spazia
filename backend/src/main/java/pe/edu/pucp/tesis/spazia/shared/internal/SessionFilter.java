package pe.edu.pucp.tesis.spazia.shared.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import pe.edu.pucp.tesis.spazia.shared.SessionResolver;

/**
 * Autentica con la cookie de sesión (SPEC-003 R10, INV-05): si el resolvedor de {@code identity} (si existe) reconoce el identificador, deja el
 * actor y su rol en el contexto de seguridad; si no, la petición sigue sin sesión y el filtro de contrato responde 401.
 */
final class SessionFilter extends OncePerRequestFilter {

  private final SessionResolver resolver;

  SessionFilter(SessionResolver resolver) {
    this.resolver = resolver;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest req, HttpServletResponse res, FilterChain chain)
      throws ServletException, IOException {
    Cookie[] cookies = req.getCookies();
    if (resolver != null && cookies != null) {
      for (Cookie c : cookies) {
        if (SessionResolver.COOKIE.equals(c.getName()) && !c.getValue().isBlank()) {
          resolver
              .resolve(c.getValue())
              .ifPresent(
                  actor ->
                      SecurityContextHolder.getContext()
                          .setAuthentication(
                              UsernamePasswordAuthenticationToken.authenticated(
                                  actor,
                                  null,
                                  List.of(new SimpleGrantedAuthority("ROLE_" + actor.role())))));
          break;
        }
      }
    }
    chain.doFilter(req, res);
  }
}
