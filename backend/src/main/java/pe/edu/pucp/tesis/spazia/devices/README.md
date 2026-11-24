# Módulo `devices` · Dispositivos

**Responsabilidad.** Nodos de borde, su configuración, órdenes, eventos, telemetría propia, modelos y despliegues.

Gestiona el ciclo de vida de los nodos y lo que se les envía; la ingesta de lecturas ambientales vive en `telemetry`.

**Paquete.** `pe.edu.pucp.tesis.spazia.devices`.

**Reglas.**
- La API pública del módulo es mínima y vive en la raíz del paquete; lo demás va en subpaquetes internos.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Estado.** Sin código todavía.
