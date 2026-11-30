package pe.edu.pucp.tesis.spazia.devices.internal.health;

import java.util.OptionalLong;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.metrics.PlatformSignals;

/**
 * Aporta a la salud de la plataforma (FE-92, D-19, N-F6-2) los nodos en línea y totales con el mismo criterio de la salud de la
 * flota ({@link FleetHealthQuery}: último mensaje dentro de 3 latidos del perfil del modo; los retirados no cuentan). La bandeja
 * de salida no es de este módulo y queda vacía, que se muestra nula y nunca 0 (INV-03).
 */
@Component
class FleetPlatformSignals implements PlatformSignals {

    private final FleetHealthQuery fleet;

    FleetPlatformSignals(FleetHealthQuery fleet) {
        this.fleet = fleet;
    }

    @Override
    public OptionalLong nodesOnline() {
        return OptionalLong.of(totals().online());
    }

    @Override
    public OptionalLong nodesTotal() {
        return OptionalLong.of(totals().total());
    }

    @Override
    public OptionalLong outboxPending() {
        return OptionalLong.empty();
    }

    /** Toda la flota no retirada, con o sin espacio: la vista de salud es del administrador. */
    private FleetHealthQuery.Counts totals() {
        return fleet.report(space -> true, true).total();
    }
}
