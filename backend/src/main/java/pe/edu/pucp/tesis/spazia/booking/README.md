# Módulo `booking` · Reservas

**Responsabilidad.** Reservas, eventos, cierres y mantenimientos del calendario de cada espacio.

Impide por construcción las reservas solapadas dentro de un mismo espacio.

**Paquete.** `pe.edu.pucp.tesis.spazia.booking`.

**Reglas.**
- La API pública del módulo es mínima y vive en la raíz del paquete; lo demás va en subpaquetes internos.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Estado.** Sin código todavía.
