package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.iot.IotClient;
import software.amazon.awssdk.services.iot.model.CertificateStatus;

/** Lectura del vencimiento en AWS IoT (certificados adjuntos al Thing, solo lectura); sin IoT configurado no consulta nada. */
@Configuration
class CertConfig {

    private static final String CERT_MARK = ":cert/";

    @Bean
    CertificateExpiryReader certificateExpiryReader(ObjectProvider<IotClient> iot) {
        IotClient client = iot.getIfAvailable();
        return client == null ? node -> Optional.empty() : node -> current(client, node);
    }

    /** El certificado activo del Thing con el vencimiento más lejano: es el que mantiene al nodo conectado. */
    private static Optional<CertificateExpiryReader.Current> current(IotClient iot, UUID nodeId) {
        return iot.listThingPrincipals(r -> r.thingName(nodeId.toString())).principals().stream()
                .filter(p -> p.contains(CERT_MARK))
                .map(p -> p.substring(p.indexOf(CERT_MARK) + CERT_MARK.length()))
                .map(id -> iot.describeCertificate(r -> r.certificateId(id)).certificateDescription())
                .filter(c -> c.status() == CertificateStatus.ACTIVE)
                .map(c -> new CertificateExpiryReader.Current(c.certificateId(), c.validity().notBefore(), c.validity().notAfter()))
                .max(Comparator.comparing(CertificateExpiryReader.Current::notAfter));
    }
}
