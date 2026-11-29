package pe.edu.pucp.tesis.spazia.integration.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.PublicNodeQuery;
import pe.edu.pucp.tesis.spazia.occupancy.PublicOccupancySeries;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery;
import pe.edu.pucp.tesis.spazia.telemetry.PublicReadingSeries;

/**
 * Adaptador de lectura de la API pública (SPEC-022 §2.1, R4): reúne las consultas publicadas de {@code space}, {@code telemetry},
 * {@code occupancy} y {@code devices} en los tipos que usa este módulo. No lee tablas ajenas; solo agregados, nunca datos personales.
 */
@Component
public class PublicReadModel {

    public record SpaceCard(UUID id, String name, String kind, String timezone, Double latitude, Double longitude, Integer capacity) {
    }

    public record Point(Instant ts, Double mean, Double min, Double max, int n) {
    }

    public record DayRow(LocalDate day, Double mean, Double min, Double max, int n) {
    }

    private final PublicSpaceQuery spaces;
    private final PublicReadingSeries readings;
    private final PublicOccupancySeries occupancy;
    private final PublicNodeQuery nodes;

    PublicReadModel(PublicSpaceQuery spaces, PublicReadingSeries readings, PublicOccupancySeries occupancy,
                    PublicNodeQuery nodes) {
        this.spaces = spaces;
        this.readings = readings;
        this.occupancy = occupancy;
        this.nodes = nodes;
    }

    /** Espacios activos del alcance, en orden de {@code space_id}, desde el cursor (exclusivo). */
    public List<SpaceCard> spaces(List<UUID> scope, UUID after, int limit) {
        return spaces.activeSpaces(scope, after, limit).stream().map(PublicReadModel::card).toList();
    }

    public Optional<SpaceCard> space(UUID id) {
        return spaces.card(id).map(PublicReadModel::card);
    }

    public List<Point> readingsByHour(UUID space, short variable, Instant from, Instant to) {
        return readings.hourly(space, variable, from, to).stream()
                .map(p -> new Point(p.hour(), p.mean(), p.min(), p.max(), p.n())).toList();
    }

    /** Filas diarias por día local; el llamador fija el instante del inicio de cada día en la zona del espacio. */
    List<DayRow> readingsByDay(UUID space, short variable, LocalDate from, LocalDate to) {
        return readings.daily(space, variable, from, to).stream()
                .map(p -> new DayRow(p.day(), p.mean(), p.min(), p.max(), p.n())).toList();
    }

    /** Aforo horario del espacio: suma de las zonas (media y máximo), con el número de minutos válidos. */
    public List<Point> occupancyByHour(UUID space, Instant from, Instant to) {
        return occupancy.hourly(space, from, to).stream()
                .map(p -> new Point(p.hour(), p.mean(), null, p.max(), p.n())).toList();
    }

    List<DayRow> occupancyByDay(UUID space, LocalDate from, LocalDate to) {
        return occupancy.daily(space, from, to).stream()
                .map(p -> new DayRow(p.day(), p.mean(), null, p.max(), p.n())).toList();
    }

    /** Nombre visible del nodo para los webhooks; nunca su identificador. */
    String nodeLabel(UUID node) {
        return nodes.label(node).orElse("Nodo del espacio");
    }

    private static SpaceCard card(PublicSpaceQuery.PublicSpaceCard c) {
        return new SpaceCard(c.spaceId(), c.name(), c.kind(), c.timezone(), c.latitude(), c.longitude(), c.capacity());
    }
}
