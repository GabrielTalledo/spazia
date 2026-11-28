package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Cableado del canal efímero (ADR-0023): sin cliente MQTT real configurado rige el doble en memoria, en el que el nodo calla y la vista
 * vence a los 30 s. El cliente por WebSocket con SigV4 se registra como otro {@link SnapshotChannel} y sustituye a este.
 */
@Configuration
class InstantConfig {

    @Bean
    @ConditionalOnMissingBean(SnapshotChannel.class)
    InMemorySnapshotChannel inMemorySnapshotChannel(@Value("${spazia.env:local}") String environment) {
        return new InMemorySnapshotChannel(environment);
    }
}
