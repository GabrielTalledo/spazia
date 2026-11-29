package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Duration;
import java.util.Set;

/** Clases y vigencias del catálogo de órdenes {@code command-catalog/1} (DLT-016): 60 s interactiva y 300 s de mantenimiento. */
final class CommandRules {

    private static final Set<String> INTERACTIVE =
            Set.of("display_message", "play_sound", "clear_display", "capture_snapshot", "capture_config_image", "set_mode");
    private static final Set<String> MAINTENANCE =
            Set.of("run_validation_capture", "restart_service", "sync_time", "flush_queue", "update_config");

    private CommandRules() {
    }

    static boolean known(String type) {
        return INTERACTIVE.contains(type) || MAINTENANCE.contains(type);
    }

    static String classOf(String type) {
        return INTERACTIVE.contains(type) ? "interactive" : "maintenance";
    }

    static Duration validity(String commandClass) {
        return Duration.ofSeconds("interactive".equals(commandClass) ? 60 : 300);
    }
}
