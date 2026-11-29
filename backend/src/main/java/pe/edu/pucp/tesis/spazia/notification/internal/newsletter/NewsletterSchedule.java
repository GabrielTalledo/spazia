package pe.edu.pucp.tesis.spazia.notification.internal.newsletter;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.scheduling.support.CronExpression;
import tools.jackson.databind.JsonNode;

/** Periodicidad de un boletín (FE-31, SPEC-026 R6): semanal o mensual en la hora local del espacio, como expresión de la tarea. */
record NewsletterSchedule(String frequency, int day, LocalTime time) {

    private static final Pattern TIME = Pattern.compile("([01][0-9]|2[0-3]):[0-5][0-9]");

    static NewsletterSchedule parse(JsonNode node) {
        String frequency = node.path("frequency").asString("");
        boolean weekly = "weekly".equals(frequency);
        if (!weekly && !"monthly".equals(frequency)) {
            throw new IllegalArgumentException("Elige un envío semanal o mensual.");
        }
        int day = node.path(weekly ? "weekday" : "day_of_month").asInt(0);
        if (day < 1 || day > (weekly ? 7 : 28)) {
            throw new IllegalArgumentException(weekly ? "Elige el día de la semana." : "Elige un día del mes entre 1 y 28.");
        }
        String time = node.path("time").asString("");
        if (!TIME.matcher(time).matches()) {
            throw new IllegalArgumentException("Escribe la hora con el formato 08:00.");
        }
        return new NewsletterSchedule(frequency, day, LocalTime.parse(time));
    }

    /** Cinco campos; el día de la semana usa 1 (lunes) a 7 (domingo). */
    String cron() {
        String clock = time.getMinute() + " " + time.getHour();
        return "weekly".equals(frequency) ? clock + " * * " + day : clock + " " + day + " * *";
    }

    static NewsletterSchedule fromCron(String cron) {
        String[] f = cron.trim().split("\\s+");
        LocalTime time = LocalTime.of(Integer.parseInt(f[1]), Integer.parseInt(f[0]));
        return "*".equals(f[2]) ? new NewsletterSchedule("weekly", Integer.parseInt(f[4]), time)
                : new NewsletterSchedule("monthly", Integer.parseInt(f[2]), time);
    }

    Instant next(Instant after, ZoneId zone) {
        ZonedDateTime next = CronExpression.parse("0 " + cron()).next(after.atZone(zone));
        return next.toInstant();
    }

    Map<String, Object> view() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("frequency", frequency);
        m.put("weekly".equals(frequency) ? "weekday" : "day_of_month", day);
        m.put("time", String.format("%02d:%02d", time.getHour(), time.getMinute()));
        return m;
    }
}
