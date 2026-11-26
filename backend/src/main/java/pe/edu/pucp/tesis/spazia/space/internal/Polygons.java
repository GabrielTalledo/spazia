package pe.edu.pucp.tesis.spazia.space.internal;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Geometría del polígono del espacio (FE-104, DLT-035): lee un {@code Polygon} GeoJSON de un solo anillo, detecta la
 * autointersección y mide la distancia en metros de un punto a su borde con una proyección plana local (suficiente a escala de un parque).
 */
final class Polygons {

    private static final double METERS_PER_DEG_LAT = 110_574.0;
    private static final double METERS_PER_DEG_LON_EQUATOR = 111_320.0;

    /** Resultado de leer el GeoJSON: vértices {@code [lon, lat]} sin repetir el cierre, o el motivo del rechazo. */
    record Parsed(List<double[]> vertices, String error, boolean selfIntersecting) {
        boolean ok() {
            return error == null && !selfIntersecting;
        }
    }

    private Polygons() {
    }

    static Parsed parse(JsonNode geo) {
        if (geo == null || !geo.isObject() || !"Polygon".equals(geo.path("type").asString())) {
            return new Parsed(List.of(), "La geometría debe ser un polígono GeoJSON.", false);
        }
        JsonNode rings = geo.path("coordinates");
        if (!rings.isArray() || rings.size() != 1) {
            return new Parsed(List.of(), "El polígono debe tener un único contorno, sin huecos.", false);
        }
        JsonNode ring = rings.get(0);
        if (!ring.isArray() || ring.size() < 4) {
            return new Parsed(List.of(), "El contorno necesita al menos tres vértices y cerrarse en el primero.", false);
        }
        List<double[]> pts = new ArrayList<>();
        for (JsonNode p : ring) {
            if (!p.isArray() || p.size() < 2 || !p.get(0).isNumber() || !p.get(1).isNumber()) {
                return new Parsed(List.of(), "Cada vértice debe ser un par [longitud, latitud].", false);
            }
            double lon = p.get(0).asDouble();
            double lat = p.get(1).asDouble();
            if (lon < -180 || lon > 180 || lat < -90 || lat > 90) {
                return new Parsed(List.of(), "Una coordenada queda fuera del rango geográfico.", false);
            }
            pts.add(new double[] {lon, lat});
        }
        double[] first = pts.get(0);
        double[] last = pts.get(pts.size() - 1);
        if (first[0] != last[0] || first[1] != last[1]) {
            return new Parsed(List.of(), "El contorno debe cerrarse en el primer vértice.", false);
        }
        pts.remove(pts.size() - 1);
        for (int i = 0; i < pts.size(); i++) {
            double[] a = pts.get(i);
            double[] b = pts.get((i + 1) % pts.size());
            if (a[0] == b[0] && a[1] == b[1]) {
                return new Parsed(List.of(), "Hay dos vértices consecutivos iguales.", false);
            }
        }
        if (Math.abs(area(pts)) == 0.0) {
            return new Parsed(List.of(), "El polígono no encierra superficie.", false);
        }
        return new Parsed(pts, null, selfIntersects(pts));
    }

    private static double area(List<double[]> p) {
        double s = 0;
        for (int i = 0; i < p.size(); i++) {
            double[] a = p.get(i);
            double[] b = p.get((i + 1) % p.size());
            s += a[0] * b[1] - b[0] * a[1];
        }
        return s / 2;
    }

    /** Verdadero si dos lados no contiguos se cruzan o se tocan. */
    static boolean selfIntersects(List<double[]> p) {
        int n = p.size();
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                boolean adjacent = j == i + 1 || (i == 0 && j == n - 1);
                if (adjacent) {
                    continue;
                }
                if (segmentsIntersect(p.get(i), p.get((i + 1) % n), p.get(j), p.get((j + 1) % n))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static double cross(double[] o, double[] a, double[] b) {
        return (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0]);
    }

    private static boolean onSegment(double[] a, double[] b, double[] c) {
        return Math.min(a[0], b[0]) <= c[0] && c[0] <= Math.max(a[0], b[0]) && Math.min(a[1], b[1]) <= c[1] && c[1] <= Math.max(a[1], b[1]);
    }

    private static boolean segmentsIntersect(double[] a, double[] b, double[] c, double[] d) {
        double d1 = cross(c, d, a);
        double d2 = cross(c, d, b);
        double d3 = cross(a, b, c);
        double d4 = cross(a, b, d);
        if (((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))) {
            return true;
        }
        return (d1 == 0 && onSegment(c, d, a)) || (d2 == 0 && onSegment(c, d, b))
                || (d3 == 0 && onSegment(a, b, c)) || (d4 == 0 && onSegment(a, b, d));
    }

    /** Distancia en metros del punto al polígono: 0 si está dentro. */
    static double distanceMeters(List<double[]> poly, double lat, double lon) {
        double kLon = METERS_PER_DEG_LON_EQUATOR * Math.cos(Math.toRadians(lat));
        List<double[]> m = new ArrayList<>();
        for (double[] v : poly) {
            m.add(new double[] {(v[0] - lon) * kLon, (v[1] - lat) * METERS_PER_DEG_LAT});
        }
        boolean inside = false;
        double best = Double.MAX_VALUE;
        for (int i = 0, j = m.size() - 1; i < m.size(); j = i++) {
            double[] a = m.get(i);
            double[] b = m.get(j);
            if ((a[1] > 0) != (b[1] > 0) && 0 < (b[0] - a[0]) * (0 - a[1]) / (b[1] - a[1]) + a[0]) {
                inside = !inside;
            }
            best = Math.min(best, distanceToSegment(a, b));
        }
        return inside ? 0.0 : best;
    }

    /** Distancia del origen al segmento {@code ab}. */
    private static double distanceToSegment(double[] a, double[] b) {
        double dx = b[0] - a[0];
        double dy = b[1] - a[1];
        double len2 = dx * dx + dy * dy;
        double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, -(a[0] * dx + a[1] * dy) / len2));
        return Math.hypot(a[0] + t * dx, a[1] + t * dy);
    }
}
