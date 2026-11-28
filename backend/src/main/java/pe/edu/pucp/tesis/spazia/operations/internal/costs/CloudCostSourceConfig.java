package pe.edu.pucp.tesis.spazia.operations.internal.costs;

import java.time.Clock;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;

/**
 * Elige la fuente del costo de nube (FE-93, SPEC-020 §2.2): con {@code spazia.costs.cloud.source=cloudwatch} lee la métrica de
 * facturación con el rol de la instancia (RNF-12); por defecto no hay fuente y el costo de nube queda sin cifra, mientras el gasto
 * de IA, que se mide en la propia plataforma, sí se informa.
 */
@Configuration
class CloudCostSourceConfig {

    /** La métrica de facturación solo existe en us-east-1. */
    @Bean
    @ConditionalOnProperty(name = "spazia.costs.cloud.source", havingValue = "cloudwatch")
    CloudCostSource cloudWatchCostSource(@Value("${spazia.costs.cloud.region:us-east-1}") String region, Clock clock) {
        return new CloudWatchCostSource(CloudWatchClient.builder().region(Region.of(region)).build(), clock);
    }

    @Bean
    @ConditionalOnMissingBean(CloudCostSource.class)
    CloudCostSource noCloudCostSource() {
        return month -> List.of();
    }
}
