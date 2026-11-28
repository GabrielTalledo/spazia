package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.alerting.api.query.AlertQuery;
import pe.edu.pucp.tesis.spazia.booking.api.query.BookingQuery;
import pe.edu.pucp.tesis.spazia.devices.api.query.NodeQuery;
import pe.edu.pucp.tesis.spazia.occupancy.api.query.OccupancyQuery;
import pe.edu.pucp.tesis.spazia.recommendation.api.query.RecommendationQuery;
import pe.edu.pucp.tesis.spazia.reporting.api.query.ReportingQuery;
import pe.edu.pucp.tesis.spazia.shared.LiveStateSource;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;

/** Servicios de lectura de los módulos dueños que usan las herramientas (FE-74, SPEC-019 R2: sin SQL en el asistente). */
@Component
record ModuleQueries(BookingQuery booking, RecommendationQuery recommendations, OccupancyQuery occupancy, AlertQuery alerts,
        ReportingQuery reporting, NodeQuery nodes, LiveStateSource live, ReadingsView readings, SpaceDirectory spaces) {
}
