package pe.edu.pucp.tesis.spazia.devices.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Barridos periódicos de dispositivos (R25, R26, AP-25, AP-26): vencimiento y reenvío de órdenes cada 5 s y enlace cada 30 s. Son
 * seguros con varias réplicas ({@code SKIP LOCKED}, transición condicional); se apagan con {@code spazia.devices.sweeps.enabled=false}.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "spazia.devices.sweeps.enabled", havingValue = "true", matchIfMissing = true)
class DeviceSweeps {

    private static final Logger LOG = LoggerFactory.getLogger(DeviceSweeps.class);

    private final CommandService commands;
    private final LinkService link;

    DeviceSweeps(CommandService commands, LinkService link) {
        this.commands = commands;
        this.link = link;
    }

    @Scheduled(fixedDelay = 5000, initialDelay = 5000)
    void commandsSweep() {
        try {
            commands.expireDue();
            commands.resendDue();
        } catch (RuntimeException e) {
            LOG.warn("Barrido de órdenes fallido; se reintenta en 5 s", e);
        }
    }

    @Scheduled(fixedDelay = 30000, initialDelay = 30000)
    void linkSweep() {
        try {
            link.sweepOffline();
        } catch (RuntimeException e) {
            LOG.warn("Barrido de enlace fallido; se reintenta en 30 s", e);
        }
    }
}
