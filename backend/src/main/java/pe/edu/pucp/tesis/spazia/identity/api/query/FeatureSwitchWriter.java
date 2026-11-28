package pe.edu.pucp.tesis.spazia.identity.api.query;

import java.util.UUID;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;

/** Cambio de un interruptor desde otro módulo, con la misma auditoría y evento que la API de interruptores (FE-84, SPEC-019 R16). */
public interface FeatureSwitchWriter {

    void set(FeatureSwitch key, boolean enabled, UUID changedBy);
}
