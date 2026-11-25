package pe.edu.pucp.tesis.spazia.shared.internal;

import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Operación getHealth: salud sin sesión para el balanceo y la reversión (R3, SPEC-005 §2.2). Solo
 * devuelve el estado, nunca datos de la plataforma.
 */
@RestController
class HealthController {

  @GetMapping("/api/v1/health")
  ResponseEntity<Map<String, String>> health() {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", "ok"));
  }
}
