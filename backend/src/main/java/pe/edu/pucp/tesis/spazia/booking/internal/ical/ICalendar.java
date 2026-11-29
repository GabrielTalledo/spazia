package pe.edu.pucp.tesis.spazia.booking.internal.ical;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Escritura de un calendario RFC 5545 con la zona {@code America/Lima} (FE-11, R19, SD-18): líneas con CRLF plegadas a 75 octetos y
 * texto escapado. Lima no aplica horario de verano, por eso el {@code VTIMEZONE} tiene un solo desfase.
 */
final class ICalendar {

    /** Evento del calendario; {@code description} y {@code location} pueden faltar. */
    record Entry(String uid, Instant startsAt, Instant endsAt, String summary, String description, String location) {
    }

    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss").withZone(LIMA);
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final int MAX_OCTETS = 75;

    private final StringBuilder out = new StringBuilder();
    private final Instant stamp;

    ICalendar(Instant stamp) {
        this.stamp = stamp;
        line("BEGIN:VCALENDAR");
        line("VERSION:2.0");
        line("PRODID:-//Spazia//Calendario//ES");
        line("CALSCALE:GREGORIAN");
        line("BEGIN:VTIMEZONE");
        line("TZID:America/Lima");
        line("BEGIN:STANDARD");
        line("DTSTART:19700101T000000");
        line("TZOFFSETFROM:-0500");
        line("TZOFFSETTO:-0500");
        line("TZNAME:-05");
        line("END:STANDARD");
        line("END:VTIMEZONE");
    }

    void add(Entry e) {
        line("BEGIN:VEVENT");
        line("UID:" + e.uid());
        line("DTSTAMP:" + UTC.format(stamp));
        line("DTSTART;TZID=America/Lima:" + LOCAL.format(e.startsAt()));
        line("DTEND;TZID=America/Lima:" + LOCAL.format(e.endsAt()));
        line("SUMMARY:" + escape(e.summary()));
        if (e.description() != null && !e.description().isBlank()) {
            line("DESCRIPTION:" + escape(e.description()));
        }
        if (e.location() != null) {
            line("LOCATION:" + escape(e.location()));
        }
        line("END:VEVENT");
    }

    /** Documento terminado; no admite más eventos. */
    String finish() {
        line("END:VCALENDAR");
        return out.toString();
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r\n", "\\n").replace("\n", "\\n")
                .replace("\r", "\\n");
    }

    /** Pliega por puntos de código, sin partir un carácter UTF-8; cada continuación empieza con un espacio. */
    private void line(String text) {
        int used = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            String c = Character.toString(cp);
            int size = c.getBytes(StandardCharsets.UTF_8).length;
            if (used + size > MAX_OCTETS) {
                out.append("\r\n ");
                used = 1;
            }
            out.append(c);
            used += size;
            i += Character.charCount(cp);
        }
        out.append("\r\n");
    }
}
