package pe.edu.pucp.tesis.spazia.devices.internal.health;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.FleetEndpoint;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/**
 * {@code getFleetHealth} (FE-60, SPEC-027 R13, DLT-037): el {@code admin} ve toda la flota, incluidos los nodos sin espacio; el
 * {@code operator}, solo los conteos de sus espacios asignados. Los nodos {@code retired} nunca cuentan.
 */
@RestController
class FleetHealthController extends FleetEndpoint {

    private final FleetHealthQuery query;

    FleetHealthController(FleetHealthQuery query) {
        this.query = query;
    }

    @GetMapping("/api/v1/fleet/health")
    Map<String, Object> health() {
        Actor actor = require(STAFF);
        boolean admin = "admin".equals(actor.role());
        FleetHealthQuery.Report report = query.report(space -> sees(actor, space), admin);
        Map<String, Object> out = counts(report.total());
        out.put("latest_agent_version", report.latestAgentVersion().orElse(null));
        out.put("by_space", report.bySpace().stream().map(c -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("space_id", c.spaceId());
            row.put("space_name", c.spaceName());
            row.putAll(counts(c));
            return row;
        }).toList());
        out.put("computed_at", report.computedAt());
        return out;
    }

    private static Map<String, Object> counts(FleetHealthQuery.Counts c) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", c.total());
        out.put("online", c.online());
        out.put("offline", c.offline());
        out.put("with_alarm", c.withAlarm());
        out.put("outdated_agent", c.outdatedAgent());
        out.put("cert_expiring", c.certExpiring());
        out.put("quarantined", c.quarantined());
        out.put("maintenance", c.maintenance());
        return out;
    }
}
