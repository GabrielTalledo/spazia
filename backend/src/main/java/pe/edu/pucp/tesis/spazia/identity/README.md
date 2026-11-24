# Módulo `identity` · Identidad

**Responsabilidad.** Usuarios, roles y autorización por rol y espacio.

Todo acceso se decide aquí; ningún otro módulo conserva reglas de permiso propias.

**Paquete.** `pe.edu.pucp.tesis.spazia.identity`.

**Reglas.**
- La API pública del módulo es mínima y vive en la raíz del paquete; lo demás va en subpaquetes internos.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Estado.** Sin código todavía.
