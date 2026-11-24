# Módulo `notification` · Notificaciones

**Responsabilidad.** Destinatarios, canales, avisos, boletín y encuestas.

Entrega los avisos que otros módulos solicitan por eventos, con presupuesto diario de envíos.

**Paquete.** `pe.edu.pucp.tesis.spazia.notification`.

**Reglas.**
- La API pública del módulo es mínima y vive en la raíz del paquete; lo demás va en subpaquetes internos.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Estado.** Sin código todavía.
