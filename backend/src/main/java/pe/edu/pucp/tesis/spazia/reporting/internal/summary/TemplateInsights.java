package pe.edu.pucp.tesis.spazia.reporting.internal.summary;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import pe.edu.pucp.tesis.spazia.reporting.Fact;
import pe.edu.pucp.tesis.spazia.reporting.Insights;

/**
 * Lectura de un reporte por reglas fijas (FE-115, D-10, INV-09): estado de las metas y completitud de los datos, sin modelo ni costo,
 * para que haya interpretación con la IA apagada, caída o sin presupuesto. No atribuye causas ni compara periodos.
 */
final class TemplateInsights {

    private static final String DETAIL_SUFFIX = " (detalle)";
    private static final String GOALS = "summary.";
    private static final Pattern DAYS = Pattern.compile("(\\d+) de (\\d+)");
    /** Completitud mínima para leer un indicador sin reservas [SUPUESTO]. */
    private static final int MIN_PERCENT = 95;
    private static final List<String> STATES = List.of("Fuera de meta", "En aviso", "Sin dato", "En meta");

    private record Goal(String name, String state, String factId) {
    }

    private TemplateInsights() {
    }

    static Insights of(List<Fact> facts) {
        List<Goal> goals = new ArrayList<>();
        List<Insights.Point> gaps = new ArrayList<>();
        List<String> measured = new ArrayList<>();
        for (Fact f : facts) {
            if (!f.factId().endsWith(".detail") || f.text() == null) {
                continue;
            }
            String name = name(f.label());
            if (f.factId().startsWith(GOALS)) {
                goals.add(new Goal(name, f.text(), f.factId()));
                continue;
            }
            Matcher days = DAYS.matcher(f.text());
            if (days.matches() && Long.parseLong(days.group(2)) > 0) {
                measured.add(f.factId());
                long with = Long.parseLong(days.group(1));
                if (with * 100 < Long.parseLong(days.group(2)) * MIN_PERCENT) {
                    gaps.add(point(name + (with == 0 ? ": sin dato en el periodo." : ": " + f.text() + " días con dato."), f.factId()));
                }
            }
        }
        goals.sort(Comparator.comparingInt((Goal g) -> STATES.indexOf(g.state())));
        List<Insights.Point> findings = new ArrayList<>(goals.stream().map(TemplateInsights::finding).toList());
        findings.addAll(gaps);
        return new Insights(first(findings, 6), conclusions(goals, gaps, measured), first(recommendations(goals, gaps), 5), 0);
    }

    private static Insights.Point finding(Goal g) {
        String state = switch (g.state()) {
            case "En meta" -> "dentro de la meta en el periodo.";
            case "En aviso" -> "en nivel de aviso respecto de su meta.";
            case "Fuera de meta" -> "fuera de la meta.";
            default -> "sin dato para evaluar la meta.";
        };
        return point(g.name() + ": " + state, g.factId());
    }

    private static List<Insights.Point> conclusions(List<Goal> goals, List<Insights.Point> gaps, List<String> measured) {
        List<Insights.Point> out = new ArrayList<>();
        if (!goals.isEmpty()) {
            out.add(new Insights.Point("Metas evaluadas: %d; en meta: %d, en aviso: %d, fuera de meta: %d, sin dato: %d.".formatted(
                    goals.size(), count(goals, "En meta"), count(goals, "En aviso"), count(goals, "Fuera de meta"),
                    count(goals, "Sin dato")), goals.stream().map(Goal::factId).toList()));
        }
        if (!gaps.isEmpty()) {
            out.add(new Insights.Point("Hay indicadores con menos del 95 % de días con dato: sus valores deben leerse con cautela.",
                    ids(gaps)));
        } else if (!measured.isEmpty()) {
            out.add(new Insights.Point("Los indicadores medidos tienen datos en al menos el 95 % de los días.", measured));
        }
        return out;
    }

    private static List<Insights.Point> recommendations(List<Goal> goals, List<Insights.Point> gaps) {
        List<Insights.Point> out = new ArrayList<>();
        for (Goal g : goals) {
            if ("Fuera de meta".equals(g.state())) {
                out.add(point("Revisar lo ocurrido con «" + g.name() + "» en el periodo y definir una acción.", g.factId()));
            } else if ("En aviso".equals(g.state())) {
                out.add(point("Dar seguimiento a «" + g.name() + "» antes de que quede fuera de meta.", g.factId()));
            }
        }
        if (!gaps.isEmpty()) {
            out.add(new Insights.Point("Revisar el funcionamiento y la conexión de los equipos antes de decidir con indicadores "
                    + "incompletos.", ids(gaps)));
        }
        return out;
    }

    private static String name(String label) {
        String plain = label.endsWith(DETAIL_SUFFIX) ? label.substring(0, label.length() - DETAIL_SUFFIX.length()) : label;
        return plain.substring(plain.indexOf(": ") < 0 ? 0 : plain.indexOf(": ") + 2);
    }

    private static Insights.Point point(String text, String factId) {
        return new Insights.Point(text, List.of(factId));
    }

    private static List<String> ids(List<Insights.Point> points) {
        return points.stream().flatMap(p -> p.factIds().stream()).limit(5).toList();
    }

    private static long count(List<Goal> goals, String state) {
        return goals.stream().filter(g -> state.equals(g.state())).count();
    }

    private static List<Insights.Point> first(List<Insights.Point> points, int max) {
        return List.copyOf(points.subList(0, Math.min(max, points.size())));
    }
}
