# SPEC-027 · Flota: baja y reasignación, certificados, actualización por etapas, salud y modos

| Campo | Valor |
|---|---|
| **Fase** | F5 (LOTE-F5-04; contratos cerrados en LOTE-F5-01) |
| **Estado** | aprobada (contratos cerrados) |
| **FE** | FE-53 · FE-54 · FE-57 · FE-59 · FE-60 |
| **RF** | — (las FE citadas son la fuente) |
| **RNF** | RNF-20 |
| **D** | D-06 (configuración por *Shadow*), D-07 (órdenes y Jobs), D-28 (nodo dividido), D-25 |
| **INV** | INV-12 (el despliegue nunca deja al nodo sin publicar), INV-06 (cosa = `node_id`, ámbito del nodo), INV-15 (topes y cuarentena), INV-05 |
| **PV/CP** | PV-14 · CP-38 · CP-39 (huecos: alarma y auditoría de cuarentena) |
| **SD** | — |
| **Deltas activos** | DLT-017, DLT-028 (TOTP para despliegue de flota; 5 msg/s por nodo, cuarentena a 100/s durante 10 s), DLT-037, DLT-038 |
| **Fuentes leídas íntegras** | 02 §5.8; 03 D-06, D-07, D-28, §13, §13.3, INV-06, INV-12, INV-15, RG-07; ADR-0014; DELTAS citados; `spazia-api` 1.15.0; `node-messaging` 1.2.0; `job-document.v1`, `command-catalog.v1`, `node-config.v2`; migraciones `devices` vigentes; `node_provisioner/handler.py` |

Marcas: [SUPUESTO] lleva valor por defecto; no quedan aclaraciones pendientes. La rotación se decide en ADR-0028.

## 1. Requisitos

**Historias por rol.**
- Como `admin`, quiero dar de baja un nodo con su certificado revocado, rotar certificados antes de que venzan y actualizar el agente por etapas con aborto automático, para operar la flota sin dejar nodos sin conexión.
- Como `operator`, quiero ver la salud de los nodos de mis espacios y poner un espacio o un nodo en modo evento o mantenimiento.

**Requisitos (EARS).**

FE-53 · Baja y reasignación (RG-07)
- **R1.** Cuando un `admin` con TOTP da de baja un nodo, el sistema debe revocar todos sus certificados no revocados (`UpdateCertificate` → `REVOKED`), separar política y principal de la cosa, cerrar su asignación vigente, cancelar sus ejecuciones de Job abiertas, dejarlo `retired` con `decommissioned_at` y excluirlo de la salud.
- **R2.** Cuando llegan mensajes de un nodo `retired`, la ingesta debe descartarlos y contarlos (`devices.ingest.rejected{reason=retired}`).
- **R3.** Cuando un nodo activo se reasigna a otro espacio (`assignNode`, vigente), el sistema debe cerrar la asignación anterior conservando su historia; con un nodo `retired`, debe responder 409 `node_retired`.

FE-54 · Vigencia y rotación
- **R4.** Cuando a un certificado activo le quedan 30 días o menos, la tarea `cert_expiry` debe avisar a los `admin` una sola vez por certificado y umbral (30, 7, 1 días); tras una rotación, los umbrales se cuentan para el certificado nuevo.
- **R5.** Cuando un `admin` con TOTP pide rotar, o la tarea `cert_expiry` encuentra un certificado con ≤ 14 días [SUPUESTO] sin rotación en curso, el sistema debe crear un Job de rotación; el nodo genera el par de claves y el CSR, el núcleo obtiene el certificado firmado por el aprovisionador, el nodo conecta con el nuevo y lo informa, y solo entonces el anterior se revoca.
- **R6.** Cuando el nodo no logra conectar con el certificado nuevo, debe seguir con el anterior y publicando (INV-12); el núcleo debe revocar el nuevo y marcar la rotación `failed`.
- **R7.** La clave privada nunca sale del nodo: ningún mensaje, registro ni respuesta la contiene.

FE-57 · Actualización del agente por etapas (D-07, INV-12)
- **R8.** Cuando un `admin` con TOTP crea un despliegue del agente, el sistema debe ejecutar la etapa 1 (grupo de prueba `canary`, o la primera etapa explícita) y promover a la siguiente solo si la etapa anterior termina sin superar el umbral de fallas.
- **R9.** Cuando falla el 10 % o más de los nodos de una etapa (`failed`, `rejected`, `expired` o `rolled_back`), el sistema debe abortar el despliegue: cancelar los Jobs abiertos (`abortConfig` con `thresholdPercentage = 10` y comprobación propia del núcleo) y dejar `state = aborted`, `abort_reason = failure_ratio`.
- **R10.** Cuando el nodo no puede activar la versión nueva, debe volver a la anterior (dos directorios de versión), seguir publicando y reportar `deploy_failed` (INV-12).
- **R11.** Cuando el modo de promoción es `manual`, el sistema debe esperar `promoteAgentDeployment`; un `admin` puede abortar en cualquier momento.
- **R12.** El sistema debe mapear los estados de ejecución de Jobs al vocabulario de D-07: `QUEUED` → `sent`, `IN_PROGRESS` → `executing`, `SUCCEEDED` → `active`, `FAILED` → `failed`, `REJECTED` → `rejected`, `TIMED_OUT` → `expired`, `CANCELED` → `aborted`.

FE-60 · Salud agregada
- **R13.** Cuando un `operator` (sus espacios) o un `admin` pide la salud de la flota, el sistema debe devolver conteos exactos de nodos en línea, fuera de línea, con alarma abierta, con versión de agente desactualizada, con certificado por vencer (≤ 30 días), en cuarentena y en mantenimiento, total y por espacio, sin nodos `retired`.

FE-59 · Modos (D-06, D-28)
- **R14.** Cuando un `operator` del espacio o un `admin` cambia el modo de un nodo o de un espacio a `normal`, `event` o `maintenance`, el sistema debe escribir en la *Shadow* `config` el modo y los parámetros del perfil (`node_mode_profile`) y enviar la orden `set_mode` para efecto inmediato.
- **R15.** Cuando el nodo recibe un modo, debe aplicar intervalos y plantilla de pantalla del perfil, informar `mode` en la *Shadow* reportada y aceptarlo solo de sus propios temas (INV-06).
- **R16.** Cuando se cambia el modo de un espacio, el sistema debe aplicarlo a todos sus nodos activos salvo a los que tengan un modo propio fijado por nodo después.

CP-39 · Huecos de cuarentena (INV-15)
- **R17.** Cuando un nodo entra en cuarentena o sale de ella, el sistema debe emitir la métrica que dispara la alarma de CloudWatch y escribir un evento de auditoría con actor (sistema o `admin`) y motivo.

**Criterios de aceptación (dado/cuando/entonces).**
- **R1.** Dado un nodo activo con certificado `active`, cuando se da de baja con TOTP, entonces el doble de IoT registra `UpdateCertificate(REVOKED)` y la separación, `node_certificate.status = revoked` (`decommissioned`), el nodo queda `retired` y no aparece en la salud; sin TOTP, 403 `totp_required`.
- **R2.** Dado un nodo `retired`, cuando llega una lectura suya, entonces se descarta y no se persiste.
- **R3.** Dado un nodo `retired`, cuando se intenta asignar, entonces 409 `node_retired`; dado uno activo, cuando se reasigna, entonces la asignación anterior conserva `valid_to` y sus lecturas siguen en el espacio anterior.
- **R4.** Dado un certificado con 30 días restantes, cuando la tarea corre dos veces, entonces sale un solo aviso.
- **R5.** Dado el emulador, cuando se rota, entonces el certificado nuevo queda `active`, el anterior `revoked` (`rotated`) después del informe de conexión, nunca antes.
- **R6.** Dado el emulador con fallo forzado al conectar con el nuevo, cuando se rota, entonces sigue publicando con el anterior, la rotación queda `failed` y el nuevo `revoked` (`rotation_failed`).
- **R7.** Dado el registro de mensajes publicados por el emulador durante la rotación, cuando se buscan las marcas `PRIVATE KEY`, entonces no aparecen; la clave se guarda con permisos 0600.
- **R8–R9.** Dados 10 nodos emulados (etapa 1: 2, etapa 2: 8) con 1 falla en la etapa 2, cuando avanza el despliegue, entonces queda `aborted` con `abort_reason = failure_ratio` y ningún Job abierto; PV-14 y CP-38 siguen en verde.
- **R10.** Dado un artefacto que no arranca, cuando el nodo lo activa, entonces vuelve a la versión anterior, publica y reporta `deploy_failed`.
- **R11.** Dado un despliegue `manual`, cuando la etapa 1 termina bien, entonces queda `awaiting_promotion` hasta `promoteAgentDeployment`.
- **R12.** Dada una ejecución `TIMED_OUT`, cuando se sondea, entonces el nodo del despliegue queda `expired` y cuenta como falla.
- **R13.** Dada una flota mixta (2 en línea, 1 fuera de línea, 1 con alarma, 1 desactualizado, 1 por vencer, 1 en cuarentena, 1 `retired`), cuando se pide la salud, entonces cada conteo es exacto y `retired` no cuenta.
- **R14–R15.** Dado el emulador en `normal`, cuando el espacio pasa a `event`, entonces el intervalo de lecturas cambia al del perfil y la *Shadow* reportada dice `mode = event`.
- **R16.** Dado un nodo con modo propio `maintenance`, cuando su espacio pasa a `event`, entonces ese nodo sigue en `maintenance`.
- **R17.** Dado el emulador a 100 msg/s durante 10 s, cuando entra en cuarentena, entonces la métrica de alarma sube y hay fila de auditoría; al liberarlo, otra fila.

**Fuera de alcance.** Borrar la cosa de IoT (se conserva sin principales [SUPUESTO] para la historia); rotación de la CA; actualización del sistema operativo del nodo.

## 2. Diseño

### 2.1 Contratos (cerrados)

`spazia-api` **1.15.0 → 1.16.0** (subida única de LOTE-F5-01); `node-messaging` (AsyncAPI) **1.2.0 → 1.3.0**; esquemas del nodo nuevos o aditivos. Ámbito (DLT-037) y límites (DLT-028) como en SPEC-025 §2.1. Las operaciones marcadas TOTP llevan `x-sensitive: true` y responden 403 `TotpRequired`.

| operationId | Método y ruta | Roles · ámbito | Éxito | 400 | 401 | 403 | 404 | 409 | 429 |
|---|---|---|---|---|---|---|---|---|---|
| decommissionNode | POST `/api/v1/nodes/{node_id}/decommission` (TOTP) | admin · todos | 200 `Node` | sí (`reason` 1–300) | sí | sí | sí | `node_retired` | sí |
| getNodeCertificate | GET `/api/v1/nodes/{node_id}/certificate` | admin · todos | 200 `NodeCertificate` (activo) | — | sí | sí | sí | — | sí |
| listNodeCertificates | GET `/api/v1/nodes/{node_id}/certificates` | admin · todos | 200 página `NodeCertificate` | sí | sí | sí | sí | — | sí |
| rotateNodeCertificate | POST `/api/v1/nodes/{node_id}/certificate/rotate` (TOTP) | admin · todos | 202 `CertificateRotation` | — | sí | sí | sí | `rotation_in_progress`, `node_retired`, `node_offline` | sí |
| getCertificateRotation | GET `/api/v1/nodes/{node_id}/certificate-rotations/{rotation_id}` | admin · todos | 200 `CertificateRotation` | — | sí | sí | sí | — | sí |
| listFleetCertificates | GET `/api/v1/fleet/certificates?expiring_within_days` (1–365, por defecto 30) | admin · todos | 200 página `NodeCertificate` con `days_left` | sí | sí | sí | — | — | sí |
| getAgentDeployment | GET `/api/v1/agent-deployments/{agent_deployment_id}` | admin · todos | 200 `AgentDeployment` | — | sí | sí | sí | — | sí |
| promoteAgentDeployment | POST `/api/v1/agent-deployments/{agent_deployment_id}/promote` (TOTP) | admin · todos | 200 | — | sí | sí | sí | `deployment_not_awaiting` | sí |
| abortAgentDeployment | POST `/api/v1/agent-deployments/{agent_deployment_id}/abort` | admin · todos | 200 | — | sí | sí | sí | `deployment_finished` | sí |
| getFleetHealth | GET `/api/v1/fleet/health` | operator · asignado; admin · todos | 200 `FleetHealth` | — | sí | sí | — | — | sí |
| setNodeMode | PUT `/api/v1/nodes/{node_id}/mode` | operator · asignado; admin · todos | 200 `NodeModeState` | sí | sí | sí | sí | `node_retired`, `node_quarantined` | sí |
| setSpaceMode | PUT `/api/v1/spaces/{space_id}/mode` | operator · asignado; admin · todos | 200 `SpaceModeResult` | sí | sí | sí | sí | — | sí |
| listNodeModeProfiles | GET `/api/v1/node-mode-profiles` | operator, admin | 200 [`NodeModeProfile`] | — | sí | sí | — | — | sí |
| updateNodeModeProfile | PUT `/api/v1/node-mode-profiles/{mode}` | admin · todos | 200 `NodeModeProfile` | sí | sí | sí | sí | `version_conflict` | sí |

**Operaciones nuevas: 14.** Cambian sin romper: `createAgentDeployment` (acepta `stages` omitido → etapa 1 = nodos `fleet_group = canary`, etapa 2 = resto; `promotion` ∈ {`auto`, `manual`}, por defecto `auto`); `assignNode` (nuevo 409 `node_retired`).

**Esquemas nuevos o ampliados.**
- `Node` + `mode` ∈ {`normal`, `event`, `maintenance`} ro, `mode_source` ∈ {`default`, `space`, `node`} ro, `fleet_group` ∈ {`canary`, `general`} (editable por `admin` en `updateNode`), `decommissioned_at` ro, `cert_not_after` ro.
- `NodeCertificate` {`certificate_id` (64 hex), `node_id`, `status` ∈ {`pending`, `active`, `revoked`}, `not_before`, `not_after`, `days_left` ro, `activated_at`, `revoked_at`, `revoke_reason` ∈ {`rotated`, `decommissioned`, `rotation_failed`, `compromised`} o `null`}. Nunca incluye material de clave.
- `CertificateRotation` {`rotation_id`, `node_id`, `trigger` ∈ {`manual`, `scheduled`}, `status` ∈ {`requested`, `csr_received`, `issued`, `succeeded`, `failed`, `expired`}, `old_certificate_id`, `new_certificate_id` o `null`, `failure_code` ∈ {`csr_invalid`, `connect_failed`, `timeout`, `issue_failed`} o `null`, `created_at`, `finished_at`}.
- `AgentDeployment` + `promotion`, `current_stage`, `abort_threshold_pct` (`const: 10`; equivale al `abort_failure_ratio = 0.1` vigente, que se conserva), `abort_reason` ∈ {`failure_ratio`, `manual`, `timeout`} o `null`, `stages[].status` ∈ {`pending`, `in_progress`, `succeeded`, `failed`, `aborted`}, `stages[].failed_count`, `stages[].total_count`, `nodes[]` {`node_id`, `stage`, `status` (R12)}; `state` añade `awaiting_promotion`.
- `FleetHealth` {`total`, `online`, `offline`, `with_alarm`, `outdated_agent`, `cert_expiring`, `quarantined`, `maintenance`, `latest_agent_version`, `by_space`: [{`space_id`, `space_name`, mismos conteos}], `computed_at`}. En línea = último latido dentro de 3 intervalos de latido del perfil [SUPUESTO].
- `NodeModeChange` {`mode`, `reason` opcional 0–200}; `NodeModeState` {`node_id`, `mode`, `mode_source`, `applied`: booleano (reportado por la *Shadow*), `changed_at`}; `SpaceModeResult` {`space_id`, `mode`, `nodes`: [`NodeModeState`], `skipped`: [{`node_id`, `reason` ∈ {`node_override`, `quarantined`, `retired`}}]}.
- `NodeModeProfile` {`mode`, `reading_interval_s` 10–3600, `heartbeat_interval_s` 30–600, `capture_interval_s` 10–3600 o `null` (visión en pausa), `display_template` ∈ {`standard`, `event`, `maintenance`}, `version` ro}. Semillas [SUPUESTO]: `normal` 60/60/300/`standard`; `event` 30/60/60/`event`; `maintenance` 300/120/`null`/`maintenance`. Solo en la configuración del nodo (`node-config.v2`), `capture_interval_s` ausente significa lo mismo que `null`, porque la *Shadow* elimina las claves nulas; la API no cambia.

**Mensajería del nodo** (`node-messaging` 1.3.0 y `contracts/schemas/`):
- Esquema nuevo `cert-rotation-job.v1` (`urn:spazia:schema:cert-rotation-job:1`): documento de Job {`v`: 1, `operation`: `rotate_certificate`, `rotation_id` uuid, `key_algorithm`: `ec_p256`, `subject_cn` = `node_id`}. Se separa de `job-document.v1` porque este exige `artifact`.
- Canal nuevo `ingestCsr` (nodo → nube): `$aws/rules/tesis_spazia_{env}_ingest/v1/{node_id}/csr`, mensaje `cert-csr.v1` {`v`: 1, `rotation_id`, `csr_pem` (PKCS#10 PEM, ≤ 2048 B)}; solo clave pública.
- Canal nuevo `certIssued` (nube → nodo): `tesis-spazia/{env}/v1/{node_id}/cert/issued`, mensaje `cert-issued.v1` {`v`: 1, `rotation_id`, `certificate_id`, `certificate_pem`, `not_after`}.
- `event.v1` añade dos tipos por `ingestEvent`: `certificate_rotated` {`rotation_id`, `certificate_id`}, publicado por el nodo ya conectado con el certificado nuevo (es el informe de R5 que autoriza revocar el anterior; el Job termina `SUCCEEDED` después), y `mode_changed` {`mode`, `profile_version`}, publicado al aplicar un modo.
- `node-config.v2` (el `desired` de la *Shadow* `config`, que `shadow-config.v1` referencia) añade opcionales `mode` y `mode_profile` {intervalos y `display_template`}; `shadow-reported.v1` añade opcional `mode`. Cambio aditivo, sin nueva versión mayor.
- `command-catalog.v1`: orden nueva `set_mode` (clase `interactive`, 60 s; roles `operator`, `admin`; parámetros `{mode}`).
- `job-document.v1` sin cambios; los estados de su ejecución se mapean por R12.

### 2.2 Módulos y puertos

- `devices` (dueño). Puertos en `devices.api` (como SPEC-028): `devices.api.FleetHealth` (consulta de conteos, para tablero y asistente), `devices.api.NodeModes` (`setNodeMode`, `setSpaceMode`; lo usa `operations` para los planes de mantenimiento), `devices.api.MaintenanceCommands` (entrar y salir de `maintenance` por plan). `CloudNodeProvisioner` (vigente) gana `rotateIssue(nodeId, csrPem)` y `detach(nodeId, certificateId)` (acciones `rotate_issue` y `detach` del aprovisionador); la revocación usa `UpdateCertificate` del rol del núcleo (ADR-0014, ADR-0028).
- Eventos (paquete raíz): `NodeDecommissioned(nodeId, spaceId)`, `CertificateRotated(nodeId, oldCertificateId, newCertificateId)`, `CertificateRotationFailed(nodeId, rotationId, code)`, `NodeModeChanged(nodeId, mode, source)`, `AgentDeploymentAborted(deploymentId, reason)`, `NodeQuarantineChanged(nodeId, entered, actor)`. `audit` consume los de baja, rotación, modo y cuarentena; `notification` avisa a `admin` de rotación fallida y aborto.
- Tareas: `cert_expiry` (vigente) amplía su manejador con R4 y la rotación preventiva de R5; el sondeo de Jobs de F4 cubre despliegues y rotaciones.

### 2.3 Datos y migraciones (`devices`, una migración nueva)

| Tabla | Columnas (tipo, restricción) |
|---|---|
| `node` (ALTER) | `decommissioned_at timestamptz NULL`, `decommission_reason text NULL`, `CHECK ((status = 'retired') = (decommissioned_at IS NOT NULL))` (las filas `retired` previas reciben `decommissioned_at = updated_at` en la migración), `mode text NOT NULL DEFAULT 'normal' CHECK (mode IN ('normal','event','maintenance'))`, `mode_source text NOT NULL DEFAULT 'default' CHECK (IN ('default','space','node'))`, `mode_changed_at timestamptz NULL`, `fleet_group text NOT NULL DEFAULT 'general' CHECK (IN ('canary','general'))`; `cert_notice_days` pasa a `node_certificate` |
| `node_certificate` | `certificate_id text PK CHECK (certificate_id ~ '^[0-9a-f]{64}$')`, `node_id uuid NOT NULL FK node`, **`status text NOT NULL CHECK (status IN ('pending','active','revoked'))`**, `not_before timestamptz NOT NULL`, `not_after timestamptz NOT NULL CHECK (not_after > not_before)`, `created_at`, `activated_at`, `revoked_at timestamptz NULL`, `revoke_reason text NULL CHECK (IN ('rotated','decommissioned','rotation_failed','compromised'))`, `CHECK ((status = 'revoked') = (revoked_at IS NOT NULL AND revoke_reason IS NOT NULL))`, `notice_days_sent smallint[] NOT NULL DEFAULT '{}'`; únicos parciales `(node_id) WHERE status = 'active'` y `(node_id) WHERE status = 'pending'`; índice `(not_after) WHERE status = 'active'`. Relleno inicial desde `node_onboarding.certificate_id` y `node.cert_not_after` |
| `certificate_rotation` | `rotation_id uuid PK`, `node_id uuid NOT NULL FK`, `old_certificate_id text NOT NULL FK node_certificate`, `new_certificate_id text NULL FK node_certificate`, `job_id text NULL`, `trigger text NOT NULL CHECK (IN ('manual','scheduled'))`, `status text NOT NULL CHECK (IN ('requested','csr_received','issued','succeeded','failed','expired'))`, `failure_code text NULL`, `requested_by uuid NULL`, `created_at`, `finished_at timestamptz NULL`, `CHECK ((status IN ('requested','csr_received','issued')) = (finished_at IS NULL))`; único parcial `(node_id) WHERE finished_at IS NULL` |
| `agent_deployment` (ALTER) | `abort_threshold_pct smallint NOT NULL DEFAULT 10 CHECK (abort_threshold_pct = 10)`, `promotion text NOT NULL DEFAULT 'auto' CHECK (IN ('auto','manual'))`, `current_stage smallint NULL CHECK (current_stage >= 1)`, `abort_reason text NULL CHECK (IN ('failure_ratio','manual','timeout'))`, `ck_agent_deployment_state` añade `'awaiting_promotion'` (abierto: `finished_at IS NULL`), `CHECK ((state = 'aborted') = (abort_reason IS NOT NULL))` |
| `agent_deployment_stage` | PK `(agent_deployment_id, stage)`, `job_id text NULL UNIQUE`, `status text NOT NULL CHECK (IN ('pending','in_progress','succeeded','failed','aborted'))`, `total_count integer NOT NULL CHECK (> 0)`, `failed_count integer NOT NULL DEFAULT 0 CHECK (failed_count BETWEEN 0 AND total_count)`, `started_at`, `finished_at`; **etapas: 1 = grupo de prueba, 2..n = resto; una etapa solo inicia si la anterior es `succeeded`** (comprobado en servicio y por `CHECK` de orden en la transición) |
| `agent_deployment_node` (ALTER) | `ck_agent_deployment_node_status` pasa a `('pending','sent','executing','active','failed','rolled_back','superseded','rejected','expired','aborted')`; la migración convierte `deploying` → `executing` (R12) |
| `node_mode_profile` | `mode text PK CHECK (IN ('normal','event','maintenance'))`, `reading_interval_s integer NOT NULL CHECK (BETWEEN 10 AND 3600)`, `heartbeat_interval_s integer NOT NULL CHECK (BETWEEN 30 AND 600)`, `capture_interval_s integer NULL CHECK (BETWEEN 10 AND 3600)`, `display_template text NOT NULL CHECK (IN ('standard','event','maintenance'))`, `updated_by uuid NULL`, `updated_at timestamptz NOT NULL`, `version integer NOT NULL DEFAULT 0`; 3 filas semilla |

Regla de aborto (R9): tras cada cambio de estado de un nodo, `failed_count * 100 >= abort_threshold_pct * total_count` en la etapa en curso → aborto en la misma transacción (bloqueo de la fila de la etapa). `abortConfig` del Job usa `failureType` `FAILED`, `REJECTED` y `TIMED_OUT`, `thresholdPercentage = 10`, `minNumberOfExecutedThings = 1`, `action = CANCEL`.

### 2.4 Seguridad por rol y espacio

Baja, rotación, promoción y perfiles: solo `admin`; baja, rotación y promoción con TOTP (DLT-028). Salud y modos: `operator` solo en sus espacios (403/404 de DLT-037). El núcleo no tiene `Create*` ni `Attach*` de IoT (ADR-0014): firma y adjunta el aprovisionador. El nodo solo publica y recibe en temas con su `node_id` (política con variables de cosa, INV-06).

### 2.5 Observabilidad

Métricas: `devices.cert.days_left{node}` (mínimo de la flota), `devices.cert.rotation{result}`, `devices.agent.deployment{state}`, `devices.quarantine.active` (alarma de CloudWatch `tesis-spazia-<env>-node-quarantine` si > 0 durante 1 min), `devices.ingest.rejected{reason}`. Auditoría de baja, rotación, aborto, modo y cuarentena.

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Baja y reasignación | R1–R3 | doble de IoT; lectura de nodo `retired` descartada |
| T2 | Certificados: tabla, avisos y rotación (núcleo y nodo) | R4–R7 | emulador con y sin fallo de conexión; sin `PRIVATE KEY` en mensajes |
| T3 | Despliegue por etapas y aborto | R8–R12 | 10 nodos, 1 falla en etapa 2 → `aborted`; PV-14, CP-38 |
| T4 | Salud agregada | R13 | flota mixta con conteos exactos |
| T5 | Modos y perfiles (núcleo y nodo) | R14–R16 | emulador cambia intervalo y reporta `mode` |
| T6 | Cuarentena: alarma y auditoría | R17 | 100 msg/s durante 10 s → métrica y fila de auditoría |

## 4. Verificación

- **Comandos.** `./mvnw -B -ntp verify`; en `edge/`: `python -m ruff check . && python -m pytest -q`; emulador `python -m spazia_node.emulator --nodes 10 --minutes 5 --out out/`; `python -X utf8 scripts/ci/validate_contracts.py`; `IotLeastPrivilegeTest` (sigue en verde: el núcleo sin `Create*`/`Attach*`).
- **Plan de QA por invariante.** INV-12: R6 y R10 en el emulador (nunca deja de publicar). INV-06: rotación con `subject_cn` distinto del `node_id` → `csr_invalid`; mensajes en temas de otro nodo rechazados. INV-15: R17. INV-05: salud y modos con dos espacios.
- **Filas de evidencia previstas.** FE-53 (revocación), FE-54 (aviso y rotación), FE-57 (aborto al 10 %), FE-59 (modo), FE-60 (conteos), CP-39 (alarma y auditoría).
- **Capturas previstas.** Flota con salud (A y O), vigencias y rotación (A), baja con confirmación (A), despliegue por etapas con avance y aborto (A), modos por espacio (O); claro y oscuro.

## 5. Antecedente en el prototipo

El prototipo no rotaba certificados ni desplegaba por etapas. La web reutiliza las vistas de flota de F4 e importa del `frontend/` del MVP los componentes que lista LOTE-F5-04 tarea 8 (filas en `.dev/policy/frontend_importados.csv`).

## 6. Riesgos

- Nodo sin conexión tras rotar (baja · alto): el anterior sigue activo hasta el informe de conexión con el nuevo; prueba R6.
- Permisos IAM del aprovisionador insuficientes para separar principales (media · medio): ADR-0028 añade `DetachThingPrincipal` y `DetachPolicy` al aprovisionador, acotados a la cuenta y al prefijo.
- Falsos abortos con grupos pequeños (media · bajo): con 2 nodos en la etapa 1, una falla es 50 %; es el comportamiento buscado (FE-57).
- Cambio de `deploying` a `executing` (baja · medio): migración con `UPDATE` previo y adaptación del código de F4 en la tarea 4 de LOTE-F5-04.
