package pe.edu.pucp.tesis.spazia.booking.internal;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/** Paginación por cursor {@code {items, next_cursor}} de las listas de reservas (OC-02): 1 a 100 filas, 50 por omisión. */
public record Paging(Instant afterTs, UUID afterId, int size) {

    public static Paging of(String cursor, Integer limit) {
        int size = limit == null ? 50 : limit;
        if (size < 1 || size > 100) {
            throw invalid("limit", "El tamaño de página debe estar entre 1 y 100.");
        }
        if (cursor == null) {
            return new Paging(null, null, size);
        }
        try {
            Cursor after = Cursor.decode(cursor);
            return new Paging(after.ts(), after.id(), size);
        } catch (IllegalArgumentException e) {
            throw invalid("cursor", "El cursor no es válido.");
        }
    }

    /** Filas a pedir: una extra indica si hay página siguiente. */
    public int fetch() {
        return size + 1;
    }

    public <T> Map<String, Object> page(List<T> rows, Function<T, Map<String, Object>> view, Function<T, Cursor> key) {
        boolean more = rows.size() > size;
        List<T> items = more ? rows.subList(0, size) : rows;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("items", items.stream().map(view).toList());
        m.put("next_cursor", more ? key.apply(items.get(items.size() - 1)).encode() : null);
        return m;
    }

    private static BookingException invalid(String field, String message) {
        return new BookingException(400, null, null, List.of(new FieldIssue(field, message)));
    }
}
