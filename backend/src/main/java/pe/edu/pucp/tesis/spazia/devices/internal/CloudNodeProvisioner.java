package pe.edu.pucp.tesis.spazia.devices.internal;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/**
 * {@link NodeProvisioner} de la nube mientras no exista el aprovisionador con IAM propia y acotada (prefijo {@code tesis-spazia-*},
 * ADR-0014): el rol del núcleo no crea ni vincula en IoT (RNF-12, {@code IotLeastPrivilegeTest}), así que falla cerrado y el alta
 * queda {@code failed} en el paso {@code certificate} en lugar de entregar un certificado que no conecta.
 */
@Component
@ConditionalOnExpression("!'${spazia.iot.data-endpoint:}'.isBlank()")
class CloudNodeProvisioner implements NodeProvisioner {

    static final String UNAVAILABLE = "El aprovisionador de nodos de la nube no está desplegado.";

    @Override
    public Issued issue(UUID nodeId, String csrPem) {
        throw new IllegalStateException(UNAVAILABLE);
    }

    @Override
    public void attachPolicy(UUID nodeId, String certificateId) {
        throw new IllegalStateException(UNAVAILABLE);
    }
}
