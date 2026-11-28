# Módulo `integration` · Integración

**Responsabilidad.** API pública y webhooks.

Expone la plataforma a sistemas externos con credenciales propias y límites de uso.

**Paquete.** `pe.edu.pucp.tesis.spazia.integration`.

**Reglas.**
- No publica API para otros módulos y nadie depende de él (SPEC-022 §2.1 F); todo va en `internal`. Su aviso `WebhookDisabled` vive en `shared`.
- Sin dependencias circulares con otros módulos; la comunicación entre módulos usa su API pública o eventos.
- La frontera se verifica en cada compilación con Spring Modulith.
- Comentarios y documentación en español; identificadores en inglés (ver `CONVENCIONES.md`).

**Estado.** API pública y webhooks de F4; detalle en `docs/guide/modules/integration.md`.
