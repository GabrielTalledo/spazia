# Módulo `telemetry` · Telemetría

**Responsabilidad.** Ingesta de mensajes de los nodos, lecturas y agregados.

Recibe, valida y almacena las lecturas con su edad y calcula los agregados que consumen los demás módulos.

**Paquete.** `pe.edu.pucp.tesis.spazia.telemetry`.

**Reglas.**
- La API pública del módulo es mínima y vive en la raíz del paquete; lo demás va en subpaquetes internos.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Estado.** Sin código todavía.
