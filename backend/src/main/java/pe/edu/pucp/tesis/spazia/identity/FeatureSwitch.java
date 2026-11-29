package pe.edu.pucp.tesis.spazia.identity;

import java.util.Arrays;

/** Interruptores de plataforma (SPEC-019 §2.2); el código coincide con {@code feature_switch.switch_key}. */
public enum FeatureSwitch {
    AI("ai"),
    AI_ASSISTANT("ai_assistant"),
    AI_REPORT_SUMMARY("ai_report_summary"),
    AI_DAILY_OPS("ai_daily_ops"),
    EMAIL("email"),
    PUBLIC_API("public_api"),
    WEBHOOKS("webhooks"),
    INSTANT_VIEW("instant_view"),
    TELEGRAM("telegram"),
    SENSORTHINGS_FACADE("sensorthings_facade");

    private final String code;

    FeatureSwitch(String code) {
        this.code = code;
    }

    /** Código persistido y expuesto en la API. */
    public String code() {
        return code;
    }

    /** Interruptor a partir de su código; lanza {@link IllegalArgumentException} si no existe. */
    public static FeatureSwitch fromCode(String code) {
        return Arrays.stream(values())
                .filter(s -> s.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Interruptor desconocido: " + code));
    }
}
