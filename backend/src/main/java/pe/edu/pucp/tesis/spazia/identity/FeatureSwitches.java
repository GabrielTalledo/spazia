package pe.edu.pucp.tesis.spazia.identity;

/** Puerto de lectura de los interruptores de plataforma (SPEC-019 §2.2); lo consumen assistant, notification e integration. */
public interface FeatureSwitches {

    /** Valor efectivo: para los {@code AI_*} es el propio y {@code AI}; caché por réplica de 5 s como máximo. */
    boolean isEnabled(FeatureSwitch key);
}
