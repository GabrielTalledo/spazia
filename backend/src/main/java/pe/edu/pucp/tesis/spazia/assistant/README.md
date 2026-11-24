# Módulo `assistant` · Asistente

**Responsabilidad.** Asistente conversacional de la plataforma.

El proveedor del modelo se usa siempre detrás de un puerto con una implementación falsa para pruebas; existe un modo sin asistente.

**Paquete.** `pe.edu.pucp.tesis.spazia.assistant`.

**Reglas.**
- La API pública del módulo es mínima y vive en la raíz del paquete; lo demás va en subpaquetes internos.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Estado.** Sin código todavía.
