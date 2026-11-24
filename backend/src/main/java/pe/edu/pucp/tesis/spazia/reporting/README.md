# Módulo `reporting` · Reportes

**Responsabilidad.** Indicadores, reportes y exportación.

Consulta los datos ya consolidados y los presenta en forma de indicadores y archivos descargables.

**Paquete.** `pe.edu.pucp.tesis.spazia.reporting`.

**Reglas.**
- La API pública del módulo es mínima y vive en la raíz del paquete; lo demás va en subpaquetes internos.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Estado.** Sin código todavía.
