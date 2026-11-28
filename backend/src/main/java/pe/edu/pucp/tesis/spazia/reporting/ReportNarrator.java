package pe.edu.pucp.tesis.spazia.reporting;

/** SPI de narración (SPEC-020 §2.2): lo define reporting y lo implementa assistant; sin bean, la respuesta es {@code AI_DISABLED}. */
public interface ReportNarrator {

    Narration narrate(NarrationRequest request);
}
