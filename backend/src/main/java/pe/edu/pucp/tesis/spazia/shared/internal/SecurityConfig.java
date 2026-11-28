package pe.edu.pucp.tesis.spazia.shared.internal;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.session.DisableEncodeUrlFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import pe.edu.pucp.tesis.spazia.shared.SessionResolver;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Cadena de filtros del núcleo (SPEC-005 §2.2). Spring Security solo aporta la cadena; la
 * autorización por contrato y el anti-CSRF son propios hasta la sesión real (SPEC-003 tarea 5). Solo con servidor web: la orden
 * operativa de sesiones de prueba arranca sin web (SD-11).
 */
@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class SecurityConfig {

  @Bean
  SecurityFilterChain chain(
      HttpSecurity http,
      SecurityProperties props,
      ContractRegistry registry,
      ProblemFactory problems,
      ObjectProvider<SessionResolver> sessions)
      throws Exception {
    OncePerRequestFilter headers = ChainFilters.securityHeaders();
    OncePerRequestFilter correlation = ChainFilters.correlation();
    OncePerRequestFilter secret = ChainFilters.originSecret(props, problems);
    OncePerRequestFilter csrf = ChainFilters.csrf(props, registry, problems);
    OncePerRequestFilter contract = ChainFilters.contract(registry, problems);
    OncePerRequestFilter session = new SessionFilter(sessions.getIfAvailable());
    http.csrf(AbstractHttpConfigurer::disable)
        .headers(AbstractHttpConfigurer::disable)
        .anonymous(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(a -> a.anyRequest().permitAll())
        .addFilterBefore(headers, DisableEncodeUrlFilter.class)
        .addFilterAfter(correlation, headers.getClass())
        .addFilterAfter(secret, correlation.getClass())
        .addFilterAfter(csrf, secret.getClass())
        .addFilterAfter(session, SecurityContextHolderFilter.class)
        .addFilterAfter(contract, SessionFilter.class);
    return http.build();
  }
}
