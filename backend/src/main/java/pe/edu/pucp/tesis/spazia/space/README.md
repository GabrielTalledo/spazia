# Módulo `space` · Espacios

**Responsabilidad.** Espacios recreativos, zonas, geografía y fotos.

Es el eje del aislamiento entre espacios: cada dato operativo del resto de los módulos se identifica con su espacio.

**Paquete.** `pe.edu.pucp.tesis.spazia.space`.

**Reglas.**
- La API pública del módulo es mínima y vive en la raíz del paquete; lo demás va en subpaquetes internos.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Estado.** Sin código todavía.
