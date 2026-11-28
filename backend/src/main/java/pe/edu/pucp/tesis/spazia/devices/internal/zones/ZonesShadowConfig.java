package pe.edu.pucp.tesis.spazia.devices.internal.zones;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.iotdataplane.IotDataPlaneClient;
import software.amazon.awssdk.services.iotdataplane.model.GetThingShadowRequest;
import software.amazon.awssdk.services.iotdataplane.model.ResourceNotFoundException;
import software.amazon.awssdk.services.iotdataplane.model.UpdateThingShadowRequest;

/** Cableado del Shadow {@code zones}: IoT Core con punto de datos configurado y, sin él, una copia en memoria. */
@Configuration
class ZonesShadowConfig {

    private static final String BLANK = "'${spazia.iot.data-endpoint:}'.isBlank()";

    @Bean
    @ConditionalOnExpression("!" + BLANK)
    ZonesShadow awsZonesShadow(IotDataPlaneClient data) {
        return new ZonesShadow() {
            @Override
            public Optional<String> read(UUID nodeId) {
                try {
                    return Optional.of(data.getThingShadow(GetThingShadowRequest.builder().thingName(nodeId.toString())
                            .shadowName(NAME).build()).payload().asString(StandardCharsets.UTF_8));
                } catch (ResourceNotFoundException e) {
                    return Optional.empty();
                }
            }

            @Override
            public void write(UUID nodeId, String document) {
                data.updateThingShadow(UpdateThingShadowRequest.builder().thingName(nodeId.toString()).shadowName(NAME)
                        .payload(SdkBytes.fromString(document, StandardCharsets.UTF_8)).build());
            }
        };
    }

    @Bean
    @ConditionalOnExpression(BLANK)
    ZonesShadow inMemoryZonesShadow() {
        Map<UUID, String> documents = new ConcurrentHashMap<>();
        return new ZonesShadow() {
            @Override
            public Optional<String> read(UUID nodeId) {
                return Optional.ofNullable(documents.get(nodeId));
            }

            @Override
            public void write(UUID nodeId, String document) {
                documents.put(nodeId, document);
            }
        };
    }
}
