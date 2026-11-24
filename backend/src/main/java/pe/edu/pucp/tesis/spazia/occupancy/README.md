# Módulo `occupancy` · Ocupación

**Responsabilidad.** Ocupación de los espacios y de sus zonas.

Calcula y expone el nivel de ocupación a partir de los datos que llegan por `telemetry`.

**Paquete.** `pe.edu.pucp.tesis.spazia.occupancy`.

**Reglas.**
- La API pública del módulo es mínima y vive en la raíz del paquete; lo demás va en subpaquetes internos.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Estado.** Sin código todavía.
