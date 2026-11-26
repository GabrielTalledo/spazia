# Reactivación de un nodo cortado

Cuándo usarlo: un nodo quedó en `cut` (la ingesta lo cortó por ráfaga sostenida, R46, o un `admin` lo cortó a mano) y hay que devolverlo a servicio. Fuentes: SPEC-006 R42, INV-15, 03 D-05; módulo `devices` (`docs/guide/modules/devices.md`).

## Antes de empezar
- Persona con rol `admin` y TOTP reciente en la sesión (sin él, la acción responde 403).
- Causa del corte identificada: consulta `GET /api/v1/nodes/{node_id}` (`quarantine_state`) y los eventos del nodo (`GET /api/v1/nodes/{node_id}/events`). Un corte automático deja una fila `node.cut` en `audit_log`; uno manual, `node.quarantine` con la persona.
- No reactives mientras el nodo siga emitiendo en exceso: revisa su agente (`docs/runbooks/node-install.md`) y su red (`docs/runbooks/node-network.md`).

## Pasos
1. Entra al panel como `admin`, verifica el TOTP y abre el nodo en la consola de dispositivos.
2. Confirma que el estado es «cortado». Si está en cuarentena por tasa (`quarantined`), sale solo tras 60 s sin exceso; no hace falta actuar.
3. Pulsa «Reactivar» (`POST /api/v1/nodes/{node_id}/quarantine/release`). El núcleo limpia el estado, activa de nuevo el certificado de IoT y escribe `node.release` en `audit_log`.
4. Si responde 409, el nodo ya estaba activo: no hay nada que hacer. Si responde 403, renueva el TOTP.

## Comprobación
- `GET /api/v1/nodes/{node_id}` devuelve `quarantine_state` nulo.
- En menos de un minuto llega un latido y el enlace pasa a `online` (evento `NodeStatusChanged`).
- `audit_log` tiene la fila `node.release` con tu usuario.

## Cómo deshacer
Cortar de nuevo con `POST /api/v1/nodes/{node_id}/quarantine` (mismo permiso): desactiva el certificado y deja `node.quarantine` en `audit_log`. Si el nodo vuelve a cortarse solo, no reactives: revisa el agente y la ráfaga (`ingest_quarantined_nodes`).

## Límites conocidos
- La base local usa un adaptador en memoria del certificado; la activación real en AWS IoT se comprueba en la nube [NO VERIFICADO] tras aplicar los permisos de IoT (tarea 12 del lote, con «sí» del tesista).
