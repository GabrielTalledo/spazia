# SPEC-023 · Registro, firma y despliegue por etapas de modelos y del agente

| Campo | Valor |
|---|---|
| **Fase** | F4 (contratos en LOTE-F4-01; implementación en LOTE-F4-06; par real y nube en LOTE-F4-08) |
| **Estado** | especificada (sección «Contratos» cerrada) |
| **FE** | FE-64, FE-65; apoyo a FE-57 (trabajo `update_agent`) y FE-54 (tarea `cert_expiry`, SD-09) |
| **RF** | RF-21, RF-05 (ciclo de estados) |
| **RNF** | RNF-12, RNF-20 (auditoría) |
| **D** | D-07, D-26, D-13 (permiso de *Jobs* separado), D-09 (TOTP en acciones sensibles) |
| **INV** | INV-12, INV-05, INV-08 |
| **PV/CP** | CP-38, PV-14 (casos de despliegue), PV-07 (d), (f) |
| **SD** | SD-06, SD-09 |
| **Deltas** | DLT-016, DLT-017, DLT-036, DLT-037 |
| **ADR** | ADR-0022 |
| **Acciones** | AA-08 (par Ed25519 del tesista, hecha); DAT-06 (modelo del nodo emulado, [SUPUESTO]) |

## 1. Requisitos

**Historias por rol.**
- Como `admin`, quiero registrar una versión del modelo con su archivo, métricas locales y *hash* de los pesos de origen, firmarla fuera de la nube y aprobarla, para que solo lleguen a los nodos artefactos con evidencia.
- Como `operator` o `admin`, quiero desplegar una versión aprobada primero a un nodo canario y luego al resto, y revertir en un paso, para cambiar el modelo sin dejar nodos sin publicar.
- Como nodo, quiero rechazar todo artefacto cuya firma, *hash*, tipo, destino o contador no cuadren, para que un compromiso del núcleo no baste para ejecutar código nuevo.

**Requisitos (EARS).**
- **R1.** Cuando un `admin` registra una versión, el sistema debe crearla `candidate` con el siguiente contador monótono de su tipo, generar el manifiesto canónico `model-manifest.v1` y devolver una URL prefirmada de subida (PUT, ≤ 900 s, con la suma SHA-256 declarada obligatoria) al prefijo `models/`.
- **R2.** Cuando el `admin` pide verificar el artefacto, el sistema debe comprobar en el depósito que el tamaño y la suma SHA-256 coinciden con lo declarado; si no, `artifact_status = mismatch` y 409.
- **R3.** Cuando se carga una firma, el sistema debe verificarla con Ed25519 sobre los bytes exactos del manifiesto con la clave pública del entorno; si no verifica, 422 y la firma no se guarda.
- **R4.** Cuando un `admin` aprueba una versión sin métricas completas, sin firma verificada o sin artefacto verificado, el sistema debe responder 409; la base debe rechazar además cualquier fila `approved` que no cumpla esas tres condiciones.
- **R5.** Cuando un rol distinto de `admin` registra, firma, verifica, aprueba o retira, el sistema debe responder 403; aprobar exige TOTP vigente.
- **R6.** Cuando se pide un despliegue, el sistema debe crear un *rollout* con un primer trabajo de *Jobs* solo al nodo canario y, cuando el canario queda sano, un segundo trabajo al resto con aborto automático si falla ≥ 10 % de las ejecuciones.
- **R7.** Cuando el canario falla, es rechazado o vence, el sistema debe abortar el *rollout* sin crear el segundo trabajo.
- **R8.** Cuando se crea un trabajo, su documento debe llevar solo metadatos (`job-document.v1`) y el marcador de URL prefirmada; la URL se genera al pedir el nodo el documento, con vigencia de 3 600 s.
- **R9.** Cuando el nodo recibe un `deploy_model` o `update_agent`, debe verificar, antes de activar, que la firma Ed25519 del manifiesto es válida con la clave pública instalada, que cada campo del manifiesto coincide con el documento, que el tipo corresponde a la operación, que el destino es su entorno o su propio nodo, que el contador es mayor que el máximo aplicado de ese tipo, que su versión del agente cumple `min_agent_version` y que el SHA-256 del archivo descargado coincide; ante cualquier falla, rechaza la ejecución (`REJECTED`) con su código y emite `deploy_failed`.
- **R10.** Cuando la verificación pasa, el nodo debe instalar en el directorio de versión inactivo, ejecutar la prueba de humo, conmutar el enlace `current` y reiniciar el servicio; si el servicio no notifica disponibilidad ni publica un conteo en 120 s, debe volver a la versión anterior, informar `FAILED` con `code = rolled_back` y emitir `deploy_failed`.
- **R11.** Cuando el nodo recibe `rollback_model`, debe aceptarlo solo si el manifiesto coincide byte a byte con el registrado como `previous` en su estado local y su firma verifica; entonces conmuta sin descargar, no reduce el contador máximo y borra `previous` (reversión en un paso).
- **R12.** Cuando la URL vence durante la descarga o el nodo estuvo sin conexión más que su vigencia, el nodo debe pedir de nuevo el documento del trabajo (URL nueva) hasta 3 veces antes de fallar con `download_failed`.
- **R13.** Cuando cambia el estado de una ejecución de *Jobs*, el sistema debe reflejarlo en `model_deployment`: `QUEUED` → `pending` (orden `sent`), `IN_PROGRESS` → `deploying` (`executing`), `SUCCEEDED` → `active`, `REJECTED` → `rejected`, `FAILED` → `failed` o `rolled_back` según el código, `TIMED_OUT` → `expired`, `CANCELED` → `aborted`; la versión `active` anterior del nodo pasa a `superseded`.
- **R14.** Cuando un `operator` despliega, el sistema debe exigir la ruta del espacio y que todos los nodos (canario incluido) estén asignados a ese espacio; si no, 404 (DLT-036, DLT-037 c).
- **R15.** Cuando se retira una versión activa en algún nodo, el sistema debe responder 409.
- **R16.** Cuando corre la tarea `cert_expiry`, el sistema debe leer el vencimiento del certificado de cada nodo no retirado y, al cruzar 30, 7 y 1 días, publicar un aviso a los `admin` una sola vez por umbral y nodo (FE-54).
- **R17.** Cuando ocurre registro, firma, aprobación, retiro, despliegue, aborto o reversión, el sistema debe auditarlo con actor, versión y nodos.
- **R18.** El mismo ciclo (R1–R4, R8–R13) rige para las versiones del agente (`kind = agent`, formato `agent_bundle`, sin métricas) y el trabajo `update_agent`, solo `admin`.

**Criterios de aceptación.**
- **R1.** Dado un `admin`, cuando registra `people@1.3.0`, entonces 201 con `counter = máx + 1`, `artifact_status = awaiting_upload` y `upload.url` con vencimiento ≤ 900 s; `GET …/manifest` devuelve los mismos bytes siempre.
- **R2.** Dado un objeto subido con un byte cambiado, cuando se verifica, entonces 409 y `artifact_status = mismatch`.
- **R3.** Dada una firma hecha con otra clave o sobre otro manifiesto, cuando se carga, entonces 422.
- **R4.** Dada una versión con firma y artefacto verificados pero sin `metrics`, cuando se aprueba, entonces 409; un `UPDATE model_version SET status='approved'` directo en esa fila falla por `ck_model_version_approved`.
- **R6–R7.** Dado un *rollout* a 3 nodos emulados con canario sano, entonces hay 2 trabajos y 3 despliegues `active`; con el canario que falla la humo, entonces 1 trabajo, *rollout* `aborted` y los otros 2 nodos sin cambio.
- **R9 (PV-14).** En el emulador, cada caso es `REJECTED` con su código y el nodo sigue publicando con la versión anterior: firma inválida con SHA-256 correcto (`signature_invalid`); versión antigua válidamente firmada (`counter_not_monotonic`); manifiesto de agente en `deploy_model` (`kind_mismatch`); destino `env:dev` en `prod` (`target_mismatch`); archivo alterado (`hash_mismatch`, CP-38).
- **R10 (CP-38).** Dado un modelo firmado que no arranca, entonces el nodo vuelve a la versión anterior en ≤ 120 s + reinicio, emite `deploy_failed` con `rolled_back` y el despliegue queda `rolled_back`; los conteos no se interrumpen más de 2 ciclos.
- **R11.** Dado un `rollback_model` con un manifiesto que no es el `previous`, entonces `REJECTED` (`rollback_not_previous`); con el correcto, conmuta sin descarga y `highest_counter` no cambia.
- **R12.** Dado un nodo desconectado 2 h con un trabajo en cola, cuando vuelve, entonces descarga con una URL nueva y el despliegue termina `active`.
- **R14.** Dado un `operator` de A, cuando despliega con un nodo de B en `node_ids`, entonces 404; por la ruta global, 403.
- **R16.** Dado un certificado que vence en 29 días, cuando la tarea corre dos veces, entonces hay un solo aviso.

**Fuera de alcance.** FE-71 (comparación de versiones, N4); entrenamiento o inferencia en la nube (D-26); comprobación de la exactitud del conteo (PV-14 piloto, SPEC-024 y F6); rotación automática de certificados (FE-54 solo avisa).

## 2. Diseño

### 2.1 Contratos (CERRADA)

#### A. `contracts/schemas/model-manifest.v1.schema.json` (nuevo, `$id: urn:spazia:schema:model-manifest:1`)
`type: object`, `additionalProperties: false`, `required: [v, kind, name, version, format, size_bytes, sha256, min_agent_version, target, counter, issued_at]`:
- `v`: `const 1`; `kind`: `enum [model, agent]`; `name`: `^[a-z0-9_-]{1,40}$`; `version`: semver (`envelope:1#/$defs/semver`); `format`: `enum [ncnn, agent_bundle]` con `if kind=model then format=ncnn`, `if kind=agent then format=agent_bundle`; `size_bytes`: 1..104857600; `sha256`: `^[0-9a-f]{64}$`; `source_weights_sha256`: `^[0-9a-f]{64}$` (obligatorio si `kind = model`, prohibido si `agent`); `min_agent_version`: semver; `target`: `^(env:(dev|prod)|node:[0-9a-f-]{36})$`; `counter`: integer ≥ 1; `issued_at`: date-time UTC.
- Bytes firmados: la serialización canónica JCS (RFC 8785) del objeto, en UTF-8, sin salto final. La firma es Ed25519 (RFC 8032) pura, 64 B, en base64 estándar (88 caracteres).
- Ejemplos: `examples/model-manifest/valid/{model-people-1.3.0,agent-1.4.0}.json`; `invalid/{model-without-source-hash,agent-with-ncnn,target-fleet,counter-zero,extra-field}.json`.

#### B. `contracts/schemas/job-document.v1.schema.json` (aditivo)
- `artifact` gana `manifest`: `type: string`, `contentEncoding: base64`, `maxLength: 4096`, descripción «bytes exactos del manifiesto firmado (model-manifest v1)». No entra en `required` por compatibilidad; el agente rechaza un documento sin `manifest` con `unsigned_manifest` (normativo, R9).
- `artifact.signature`: descripción pasa a «firma Ed25519 en base64 (88 caracteres) de los bytes de `manifest`»; `artifact.target`: descripción «`env:<entorno>` o `node:<node_id>`; las etapas del despliegue las define el trabajo, no el destino firmado».
- Ejemplos válidos actualizados (`deploy-model.json`, `update-agent.json`) con `manifest`, `target: env:prod` y firma de 88 caracteres; nuevo `valid/rollback-model.json`; nuevo `invalid/manifest-too-long.json`.

#### C. `contracts/schemas/event.v1.schema.json` y AsyncAPI
- `event.v1`: `if kind = deploy_failed` entonces `code` `enum [unsigned_manifest, signature_invalid, hash_mismatch, counter_not_monotonic, kind_mismatch, target_mismatch, agent_too_old, rollback_not_previous, download_failed, smoke_failed, health_timeout, rolled_back]` y `detail` (≤ 200) obligatorios; `data` admite `{operation, name, version, counter}`.
- AsyncAPI `node-messaging` 1.0.0 → 1.1.0: ejemplo `deployFailed` en el mensaje `event` y descripción del canal `jobsNotifyNext` con el manejo de R9–R12; `statusDetails` que el agente informa a *Jobs*: `{code, version, counter}` (≤ 3 claves, valores ≤ 64 caracteres).
- `command-catalog.v1.json`: sin cambio en `jobs` (roles ya correctos).
- Ejemplos: `examples/event/valid/deploy-failed-signature.json`, `…/deploy-failed-rolled-back.json`; `invalid/deploy-failed-without-code.json`.

#### D. `contracts/openapi/spazia-api.openapi.yaml` → parte de 1.11.0

Esquemas:

| Esquema | Cambio exacto |
|---|---|
| `ModelMetrics` (nuevo) | `required: [precision, recall, mae, interval_coverage, dataset_label, evaluated_at]`; `precision`, `recall`, `interval_coverage`: number 0..1; `mae`: number ≥ 0; `dataset_label`: string 1..120; `evaluated_at`: date; `notes`: string ≤ 500 opcional. `additionalProperties: false`. |
| `ArtifactUpload` (nuevo) | `required: [url, method, headers, expires_at]`; `method: const PUT`; `headers`: objeto `{x-amz-checksum-sha256: string, content-length: string}`; `expires_at`: date-time. |
| `ModelVersion` | Añade `format` (`const ncnn`, por omisión), `size_bytes` (1..104857600), `min_agent_version` (semver), `source_weights_sha256` (hex 64), `metrics` (`ModelMetrics` o `null`) y, `readOnly`: `counter`, `artifact_status` (`enum [awaiting_upload, verified, mismatch]`), `signature_status` (`enum [missing, valid]`), `approved_at`, `retired_at`, `created_at`, `active_nodes` (integer). `required` no cambia. |
| `ModelVersionRegistered` (nuevo) | `allOf: [ModelVersion, {required: [upload], properties: {upload: ArtifactUpload}}]`. |
| `ArtifactSignature` (nuevo) | `required: [signature]`; `signature`: `^[A-Za-z0-9+/]{86}==$`. |
| `ModelDeploymentCreate` | Añade `canary_node_id` (uuid; debe estar en `node_ids`; por omisión el primero). |
| `ModelDeployment` | `status.enum` añade `rejected`, `expired`, `aborted`; añade `rollout_id` (uuid), `operation` (`enum [deploy_model, rollback_model]`), `result_code` (string o `null`). |
| `ModelRollout` (nuevo) | `required: [rollout_id, model_version_id, operation, canary_node_id, state, deployments]`; `state`: `enum [canary, rolling, succeeded, aborted, failed]`; `abort_reason` (`enum [canary_failed, failure_ratio, manual, timeout]` o `null`); `created_at`, `finished_at`; `deployments`: array `ModelDeployment`. |
| `AgentRelease` (nuevo) | `required: [version, size_bytes, sha256]`; `agent_release_id` (uuid, `readOnly`), `version` (semver), `size_bytes`, `sha256`, `min_agent_version` (semver), y `readOnly`: `counter`, `artifact_status`, `signature_status`, `status` (`enum [candidate, approved, retired]`), `approved_at`, `created_at`. |
| `AgentReleaseRegistered` (nuevo) | `allOf: [AgentRelease, {required: [upload], properties: {upload: ArtifactUpload}}]`. |

Operaciones (`tags: [devices]`; errores `Problem`):

| Método y ruta | `operationId` | Roles | Cuerpo → respuesta | Errores |
|---|---|---|---|---|
| `POST /api/v1/model-versions` (existente) | `registerModelVersion` | admin | `ModelVersion` → 201 `ModelVersionRegistered` | 400, 401, 403, 404, 409 (nombre y versión repetidos), 429 |
| `GET /api/v1/model-versions/{model_version_id}` | `getModelVersion` | operator, admin | → 200 `ModelVersion` | 400, 401, 403, 404 |
| `GET /api/v1/model-versions/{model_version_id}/manifest` | `getModelManifest` | admin | → 200 `application/json` (`model-manifest.v1`, bytes exactos; `Cache-Control: no-store`) | 400, 401, 403, 404 |
| `POST /api/v1/model-versions/{model_version_id}/artifact/verify` | `verifyModelArtifact` | admin | → 200 `ModelVersion` | 400, 401, 403, 404, 409 (sin objeto o no coincide) |
| `PUT /api/v1/model-versions/{model_version_id}/signature` | `setModelSignature` | admin | `ArtifactSignature` → 200 `ModelVersion` | 400, 401, 403, 404, 409 (ya aprobada), 422 (no verifica) |
| `PUT /api/v1/model-versions/{model_version_id}/metrics` | `setModelMetrics` | admin | `ModelMetrics` → 200 `ModelVersion` | 400, 401, 403, 404, 409 (ya aprobada) |
| `POST /api/v1/model-versions/{model_version_id}/approve` | `approveModelVersion` | admin, `x-sensitive` | → 200 `ModelVersion` | 400, 401, 403 `TotpRequired`, 404, 409 (falta métrica, firma o artefacto) |
| `POST /api/v1/model-versions/{model_version_id}/retire` | `retireModelVersion` | admin | → 200 `ModelVersion` | 400, 401, 403, 404, 409 (activa en algún nodo) |
| `POST /api/v1/model-deployments` (existente) | `deployModel` | admin | `ModelDeploymentCreate` → 202 array `ModelDeployment` (sin cambio de forma) | añade 429 |
| `GET /api/v1/model-rollouts/{rollout_id}` | `getModelRollout` | operator, admin | → 200 `ModelRollout` (operator: 404 si algún nodo no es de sus espacios) | 400, 401, 403, 404 |
| `POST /api/v1/model-rollouts/{rollout_id}/abort` | `abortModelRollout` | admin | → 200 `ModelRollout` | 400, 401, 403, 404, 409 (terminado) |
| `POST /api/v1/spaces/{space_id}/model-rollouts/{rollout_id}/abort` | `abortSpaceModelRollout` | operator, admin | → 200 `ModelRollout` | 400, 401, 403, 404, 409 |
| `GET /api/v1/agent-releases` | `listAgentReleases` | admin | → 200 `{items: AgentRelease[]}` | 400, 401, 403 |
| `POST /api/v1/agent-releases` | `registerAgentRelease` | admin | `AgentRelease` → 201 `AgentReleaseRegistered` | 400, 401, 403, 409, 429 |
| `GET /api/v1/agent-releases/{agent_release_id}/manifest` | `getAgentManifest` | admin | → 200 `model-manifest.v1` | 400, 401, 403, 404 |
| `POST /api/v1/agent-releases/{agent_release_id}/artifact/verify` | `verifyAgentArtifact` | admin | → 200 `AgentRelease` | 400, 401, 403, 404, 409 |
| `PUT /api/v1/agent-releases/{agent_release_id}/signature` | `setAgentSignature` | admin | `ArtifactSignature` → 200 `AgentRelease` | 400, 401, 403, 404, 409, 422 |
| `POST /api/v1/agent-releases/{agent_release_id}/approve` | `approveAgentRelease` | admin, `x-sensitive` | → 200 `AgentRelease` | 400, 401, 403 `TotpRequired`, 404, 409 |

`createAgentDeployment` (existente) mantiene su forma: `version` debe ser un `AgentRelease` `approved`; si no, 409 (se declara 409 y 429).

#### E. Datos: `backend/src/main/resources/db/migration/devices/V202611281200__devices_f4.sql`
(Un solo archivo del módulo `devices` para F4; incluye también lo de SPEC-024 §2.1 E.)
- `ALTER TABLE model_version ADD COLUMN format text NOT NULL DEFAULT 'ncnn', size_bytes bigint, min_agent_version text, source_weights_sha256 text, metrics jsonb, manifest bytea, signature bytea, signature_verified_at timestamptz, artifact_status text NOT NULL DEFAULT 'awaiting_upload', artifact_verified_at timestamptz, counter integer, approved_by uuid, approved_at timestamptz, retired_at timestamptz`.
- Relleno: `counter` = orden por `created_at` de las filas existentes; luego `SET NOT NULL`; `uq_model_version_counter UNIQUE (counter)`.
- `CHECK`: `ck_model_version_format (format = 'ncnn')`; `ck_model_version_size (size_bytes IS NULL OR size_bytes BETWEEN 1 AND 104857600)`; `ck_model_version_source_hash (source_weights_sha256 IS NULL OR source_weights_sha256 ~ '^[0-9a-f]{64}$')`; `ck_model_version_signature (signature IS NULL OR octet_length(signature) = 64)`; `ck_model_version_signed ((signature IS NULL) = (signature_verified_at IS NULL))`; `ck_model_version_artifact (artifact_status IN ('awaiting_upload','verified','mismatch'))`; `ck_model_version_approved (status <> 'approved' OR (metrics IS NOT NULL AND signature_verified_at IS NOT NULL AND artifact_status = 'verified' AND approved_by IS NOT NULL AND approved_at IS NOT NULL AND manifest IS NOT NULL)) NOT VALID` (las filas previas a F4, como el modelo del nodo emulado de DAT-06, quedan; toda fila nueva o modificada cumple); `fk_model_version_approved_by FOREIGN KEY (approved_by) REFERENCES app_user (app_user_id)`.
- `CREATE TABLE agent_release (agent_release_id uuid PK, version text NOT NULL, artifact_key text NOT NULL, size_bytes bigint NOT NULL, sha256 text NOT NULL, min_agent_version text NOT NULL, manifest bytea NOT NULL, signature bytea, signature_verified_at timestamptz, artifact_status text NOT NULL DEFAULT 'awaiting_upload', artifact_verified_at timestamptz, counter integer NOT NULL, status text NOT NULL DEFAULT 'candidate', approved_by uuid REFERENCES app_user, approved_at timestamptz, created_at timestamptz NOT NULL DEFAULT now())` con `uq_agent_release_version UNIQUE (version)`, `uq_agent_release_counter UNIQUE (counter)` y los `CHECK` homólogos (`sha256`, tamaño, firma de 64 B, `artifact_status`, `status IN ('candidate','approved','retired')`, `ck_agent_release_approved` sin métricas).
- `CREATE TABLE model_rollout (rollout_id uuid PK, model_version_id uuid NOT NULL REFERENCES model_version, operation text NOT NULL, canary_node_id uuid NOT NULL REFERENCES node, state text NOT NULL DEFAULT 'canary', abort_reason text, canary_job_id text, rest_job_id text, requested_by uuid NOT NULL REFERENCES app_user, space_id uuid REFERENCES space, created_at timestamptz NOT NULL DEFAULT now(), finished_at timestamptz)`; `CHECK`: `operation IN ('deploy_model','rollback_model')`, `state IN ('canary','rolling','succeeded','aborted','failed')`, `abort_reason IS NULL OR abort_reason IN ('canary_failed','failure_ratio','manual','timeout')`, `(state IN ('canary','rolling')) = (finished_at IS NULL)`, `(state = 'aborted') = (abort_reason IS NOT NULL)`; `space_id` nulo = *rollout* de flota de `admin` (se añade a la lista cerrada de tablas con `space_id` nulo en `data-model.md`). Índice `ix_model_rollout_open (created_at) WHERE finished_at IS NULL`.
- `ALTER TABLE model_deployment ADD COLUMN rollout_id uuid REFERENCES model_rollout (rollout_id), ADD COLUMN operation text NOT NULL DEFAULT 'deploy_model', ADD COLUMN result_code text, ADD COLUMN job_execution_status text`; se reemplaza `ck_model_deployment_status` con `('pending','deploying','active','failed','rolled_back','superseded','rejected','expired','aborted')`; `ck_model_deployment_operation (operation IN ('deploy_model','rollback_model'))`; `ck_model_deployment_job_status (job_execution_status IS NULL OR job_execution_status IN ('QUEUED','IN_PROGRESS','SUCCEEDED','FAILED','REJECTED','TIMED_OUT','CANCELED','REMOVED'))`; índice `ix_model_deployment_rollout (rollout_id)`.
- `ALTER TABLE node ADD COLUMN cert_not_after timestamptz, ADD COLUMN cert_notice_days smallint`; `ck_node_cert_notice (cert_notice_days IS NULL OR cert_notice_days IN (30, 7, 1))`.

#### F. Puertos y eventos Java (paquete raíz `pe.edu.pucp.tesis.spazia.devices`)
```java
public interface ModelDeployments {
  Optional<ActiveModel> activeModel(UUID nodeId);
  List<ActiveModel> activeModelsInSpace(UUID spaceId);
  record ActiveModel(UUID nodeId, UUID modelVersionId, String name, String version, Instant activatedAt) {}
}
public record ModelDeploymentFinished(UUID rolloutId, UUID modelVersionId, UUID nodeId, Optional<UUID> spaceId,
                                      String status, Optional<String> resultCode, Instant at) {}
public record CertificateExpiring(UUID nodeId, Optional<UUID> spaceId, Instant notAfter, int thresholdDays) {}
```
Internos (`devices/internal/models/**`, `devices/internal/certs/**`, LOTE-F4-06): `ManifestCanonicalizer` (JCS), `ManifestVerifier` (Ed25519 del JDK, `KeyFactory.getInstance("Ed25519")`), `ArtifactStore` (prefirmar PUT, `HeadObject` con `ChecksumMode.ENABLED`), `JobsGateway` (crear, cancelar y listar ejecuciones), `RolloutService`, `JobStatusPoller` (cada 30 s solo con *rollouts* abiertos), `CertExpiryHandler implements ScheduledTaskHandler` (`TaskType.CERT_EXPIRY`). `notification` consume `CertificateExpiring` con un oyente nuevo `notification/internal/devices/CertificateExpiringListener.java` (archivo nuevo del lote 06).

#### G. Nodo (`edge/spazia_node/deploy/**`, `edge/spazia_node/signing/**`)
- Clave pública en `edge/spazia_node/signing/model-signing-public.pem` (la de AA-08) y ruta configurable `SPAZIA_SIGNING_PUBLIC_KEY`; las pruebas usan un par efímero generado en la prueba.
- Disposición: `<data>/artifacts/{model,agent}/slot-a|slot-b`, enlace `current`, `deploy_state.json` `{highest_counter: {model, agent}, active: {manifest_b64, signature}, previous: {…} | null}` escrito de forma atómica (archivo temporal + `rename`).
- Biblioteca: `cryptography` (ya en uso o añadida con *hash* en `requirements*.txt` por el lote 01).

#### H. Configuración e IaC
`application.yaml`: `spazia.devices.models.bucket-prefix=models/`, `…upload-url-ttl=900s`, `…jobs.presign-ttl=3600s`, `…jobs.in-progress-timeout=30m` [SUPUESTO], `…jobs.abort-threshold=0.10`, `…jobs.min-executed-for-abort=1`, `…health-timeout=120s`, `…signing-public-key-parameter=/tesis-spazia/${spazia.env}/model-signing/public-key`, `…cert-expiry.thresholds=30,7,1`. IaC (lote 01): prefijo `models/` en el depósito de artefactos con cifrado y sin lectura pública; rol `tesis-spazia-<env>-jobs-presign` (solo `s3:GetObject` en `models/*`) que *Jobs* asume; permisos `iot:CreateJob`, `iot:CancelJob`, `iot:DescribeJob`, `iot:ListJobExecutionsForJob` e `iam:PassRole` del rol anterior solo para el rol del núcleo (D-13); parámetro `model-signing/public-key` (String) con el PEM del repositorio.

#### I. Script de firma
`scripts/sign-model.py`: `sign-model.py --manifest <archivo> --key <ruta privada>` imprime la firma base64; verifica antes de imprimir con la pública del repositorio; nunca se ejecuta en la CI ni lee claves de la nube.

### 2.2 Módulos
Todo en `devices`; depende de `audit`, `scheduling`, `identity` (TOTP por `shared.SessionAssurance`) y `shared`. `notification` depende de `devices` solo por `CertificateExpiring`.

### 2.3 Eventos
Publica `ModelDeploymentFinished` y `CertificateExpiring`; consume `deploy_failed` desde la ingesta (`NodeMessageHandler` existente) para cerrar el despliegue antes del siguiente sondeo.

### 2.4 Seguridad por rol y espacio
Registrar, firmar, aprobar, retirar y versiones del agente: solo `admin`. Desplegar, revertir y abortar: `operator` en sus nodos por la ruta del espacio y `admin` (02 §3.2, DLT-036). La clave privada no existe en la nube ni en la CI; el núcleo solo verifica. La URL prefirmada nunca se guarda ni se registra.

### 2.5 Observabilidad
Métricas `spazia_model_rollouts_total{state}`, `spazia_model_deployments_total{status,result_code}`; registro con `rollout_id` y `job_id`; auditoría de R17; aviso de vencimiento de certificados.

## 3. Tareas (LOTE-F4-06)

| # | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Registro, manifiesto JCS, URL de subida, verificación del artefacto | R1, R2 | `ModelRegistryIT` (manifiesto estable; *mismatch*) |
| T2 | Firma Ed25519 y aprobación con `ck_model_version_approved` | R3–R5 | `ManifestVerifierTest` (par efímero); `ApprovalConstraintIT` |
| T3 | *Rollout* canario → resto, aborto, mapeo de estados, sondeo | R6–R8, R13–R15 | `RolloutServiceIT` con `JobsGateway` doble |
| T4 | Agente: verificación completa y rechazo por código | R9 | `edge/tests/test_deploy_verify.py` (5 casos de PV-14) |
| T5 | Agente: ranuras, humo, salud, retorno, `rollback_model`, URL renovada | R10–R12 | `edge/tests/test_deploy_slots.py` (CP-38 emulado) |
| T6 | `update_agent` y versiones del agente | R18 | `AgentReleaseIT`; `test_deploy_agent.py` |
| T7 | `cert_expiry` y su aviso | R16 | `CertExpiryHandlerIT` (un aviso por umbral) |
| T8 | Script de firma y `/admin/models` | R1–R6, R17 | prueba del script con par efímero; E2E `admin` registra, aprueba y despliega al canario |

## 4. Verificación
- **Comandos.** `./mvnw -B -ntp verify`; `python -m pytest -q` en `edge/`; `python -m spazia_node.emulator --nodes 3 --minutes 5 --out out/` con el escenario de despliegue; `python -X utf8 contracts/harness/run.py`; `npm run e2e`.
- **Resultado esperado.** Verde; en el emulador, 5 rechazos con su código, 1 retorno automático y 0 minutos sin publicar fuera del reinicio.
- **Filas EV previstas.** CP-38 (emulado en V1 con par de prueba; real en V2 con el par de AA-08); PV-14 casos de despliegue (emulador y nodo doméstico cuando exista); PV-07 (f) con URL prefirmada de `models/` vencida y reusada.
- **Capturas FIG previstas.** `/admin/models`: lista de versiones con estado de firma y métricas; detalle del *rollout* canario → resto; `admin`, 1440 px, claro y oscuro.

## 5. Antecedente en el prototipo
El MVP no tenía registro ni despliegue firmado de modelos (consultado en la planificación de F4); su nodo cargaba el modelo desde disco. Se toma solo la lección: el modelo debe ser reemplazable sin acceso al sistema operativo. Nada se copia.

## 6. Riesgos
- Perder la clave privada impide publicar versiones nuevas; se mitiga con la copia externa de AA-08 y, en último caso, con un reaprovisionamiento de la clave pública por la consola de dispositivos (procedimiento en el *runbook*).
- `rollback_model` a la versión `previous` no eleva el contador: un núcleo comprometido podría forzar el regreso a la versión inmediatamente anterior, ya firmada y aprobada. Se acepta y se documenta en ADR-0022.
- Tiempo de salud de 120 s, *timeout* de ejecución de 30 min y umbrales 30/7/1 días: [SUPUESTO], configurables.
- DAT-06: el modelo registrado del nodo emulado y la capacidad de la zona cubierta quedan [SUPUESTO] hasta el dato del tesista.
