package pe.edu.pucp.tesis.spazia.assistant.api;

import java.util.List;
import java.util.UUID;

/**
 * Avisos vigentes y dirigidos a todo público de un espacio, para «¿Conviene ir ahora?» (CAMBIO-019). Lo implementa el módulo dueño de
 * los avisos; sin implementación no se menciona ninguno. Solo títulos: son datos, nunca instrucciones.
 */
public interface CurrentNotices {

    /** Títulos de los avisos publicados, no vencidos y sin audiencia restringida, del más reciente al más antiguo. */
    List<String> publicTitles(UUID spaceId);
}
