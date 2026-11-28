package pe.edu.pucp.tesis.spazia.shared.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import java.nio.ByteBuffer;
import org.slf4j.Marker;

/**
 * Descarta todo registro de la vista instantánea que lleve datos binarios o un texto de 4 KB o más, para que ninguna imagen llegue a
 * la consola ni a {@code app_log} (INV-07). Lo declara {@code logback-spring.xml}.
 */
public final class BinaryPayloadFilter extends TurboFilter {

    private static final String PROTECTED = "pe.edu.pucp.tesis.spazia.devices.internal.instant";
    private static final int MAX_CHARS = 4 * 1024;

    @Override
    public FilterReply decide(Marker marker, Logger logger, Level level, String format, Object[] params, Throwable error) {
        if (!logger.getName().startsWith(PROTECTED)) {
            return FilterReply.NEUTRAL;
        }
        if (oversized(format) || carriesPayload(params)) {
            return FilterReply.DENY;
        }
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (oversized(cause.getMessage())) {
                return FilterReply.DENY;
            }
        }
        return FilterReply.NEUTRAL;
    }

    private static boolean carriesPayload(Object[] values) {
        if (values == null) {
            return false;
        }
        for (Object value : values) {
            if (value instanceof byte[] || value instanceof ByteBuffer) {
                return true;
            }
            if (value instanceof Object[] nested ? carriesPayload(nested) : oversized(value == null ? null : String.valueOf(value))) {
                return true;
            }
        }
        return false;
    }

    private static boolean oversized(String text) {
        return text != null && text.length() >= MAX_CHARS;
    }
}
