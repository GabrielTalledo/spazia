package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Duration;
import java.util.Set;

/**
 * Clases y vigencias del catálogo de órdenes {@code command-catalog/1} (DLT-016): 60 s interactiva y de diagnóstico, 300 s de
 * mantenimiento. La clase diagnostic (ADR-0025) solo viaja dentro de una sesión de mantenimiento: la ruta general no la admite.
 */
final class CommandRules {

    private static final Set<String> INTERACTIVE =
            Set.of("display_message", "play_sound", "clear_display", "capture_snapshot", "capture_config_image", "set_mode");
    private static final Set<String> MAINTENANCE =
            Set.of("run_validation_capture", "restart_service", "sync_time", "flush_queue", "update_config");
    private static final Set<String> DIAGNOSTIC = Set.of("diag_system_status", "diag_service_status", "diag_network",
            "diag_queue_status", "diag_tail_logs", "diag_sensor_read", "diag_clock");

    private CommandRules() {
    }

    /** Tipos que admite la ruta general de órdenes; los diagnósticos quedan fuera (exigen sesión). */
    static boolean known(String type) {
        return INTERACTIVE.contains(type) || MAINTENANCE.contains(type);
    }

    static boolean diagnostic(String type) {
        return DIAGNOSTIC.contains(type);
    }

    static String classOf(String type) {
        if (DIAGNOSTIC.contains(type)) {
            return "diagnostic";
        }
        return INTERACTIVE.contains(type) ? "interactive" : "maintenance";
    }

    static Duration validity(String commandClass) {
        return Duration.ofSeconds("maintenance".equals(commandClass) ? 300 : 60);
    }
}
