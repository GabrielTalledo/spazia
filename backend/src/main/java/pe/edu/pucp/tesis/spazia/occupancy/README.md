# Módulo `occupancy` · Ocupación

**Responsabilidad.** Ocupación de los espacios y de sus zonas.

Calcula y expone el nivel de ocupación a partir de los datos que llegan por `telemetry`.

**Paquete.** `pe.edu.pucp.tesis.spazia.occupancy`.

**Reglas.**
- La API pública del módulo es mínima y vive en la raíz del paquete; lo demás va en subpaquetes internos.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Nivel de ocupación (RF-14, R23).** Cada conteo guarda su nivel (`low`, `medium`, `high`) en `occupancy_count.level`, calculado en la ingesta sobre `count / space.capacity` con los umbrales del espacio (0,40 / 0,80, banda 0,05). Sin nivel previo rigen los umbrales; con él, subir exige superar umbral + banda y bajar, quedar bajo umbral - banda (0,79-0,81-0,79-0,86 cambia una sola vez, a `high`, y vuelve bajo 0,75). Un conteo nulo (`skipped`) deja nivel nulo. Al cambiar se publica `OccupancyLevelChanged`.

**Serie (RF-08).** `GET /api/v1/spaces/{space_id}/occupancy/series` exige `zone_id`; elige minuto, hora o día para no pasar de 500 puntos y reduce con LTTB si hace falta. Los huecos salen con `mean` y `max` nulos y `n_valid = 0`.

**Estado.** Ingesta de conteos, agregados, nivel y serie de lectura.
