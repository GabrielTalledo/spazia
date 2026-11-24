# Módulo `scheduling` · Programación

**Responsabilidad.** Tareas programadas y trabajos periódicos del núcleo.

El detalle de lo que programa se fija en las especificaciones; este módulo concentra el mecanismo de ejecución.

**Paquete.** `pe.edu.pucp.tesis.spazia.scheduling`.

**Reglas.**
- La API pública del módulo es mínima y vive en la raíz del paquete; lo demás va en subpaquetes internos.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Estado.** Sin código todavía.
