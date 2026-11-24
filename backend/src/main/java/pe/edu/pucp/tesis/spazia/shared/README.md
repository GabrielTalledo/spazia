# Módulo `shared` · Compartido

**Responsabilidad.** Tipos comunes, manejo de errores y utilidades sin lógica de dominio.

Debe mantenerse mínimo: lo que solo usa un módulo se queda en ese módulo.

**Paquete.** `pe.edu.pucp.tesis.spazia.shared`.

**Reglas.**
- La API pública del módulo es mínima y vive en la raíz del paquete; lo demás va en subpaquetes internos.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Estado.** Sin código todavía.
