package pe.edu.pucp.tesis.spazia.notification.internal.email;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Fechas y franjas legibles en hora de America/Lima (R17): nunca marcas UTC. */
public final class EmailDates {

    public static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final Locale ES = Locale.forLanguageTag("es-PE");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", ES);
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm", ES);

    private EmailDates() {
    }

    public static String dateTime(Instant t) {
        ZonedDateTime z = t.atZone(LIMA);
        return DATE.format(z) + ", " + HOUR.format(z);
    }

    /** «sábado 5 de diciembre», para fechas de calendario sin hora. */
    public static String date(java.time.LocalDate d) {
        return DATE.format(d);
    }

    /** «sábado 5 de diciembre, 10:00–11:30»; si cruza de día, ambas fechas. */
    public static String slot(Instant from, Instant to) {
        ZonedDateTime a = from.atZone(LIMA);
        ZonedDateTime b = to.atZone(LIMA);
        return a.toLocalDate().equals(b.toLocalDate()) ? dateTime(from) + "–" + HOUR.format(b)
                : dateTime(from) + " – " + dateTime(to);
    }
}
