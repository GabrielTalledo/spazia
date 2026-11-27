/**
 * Métricas Micrometer y objetivos de servicio (SLO) para la vista de salud del administrador (FE-92, D-19, DLT-020). Otros módulos
 * registran señales por {@link pe.edu.pucp.tesis.spazia.shared.metrics.PlatformMetrics} y aportan sus cifras por
 * {@link pe.edu.pucp.tesis.spazia.shared.metrics.PlatformSignals}, sin que {@code shared} dependa de ellos.
 */
@NamedInterface("metrics")
package pe.edu.pucp.tesis.spazia.shared.metrics;

import org.springframework.modulith.NamedInterface;
