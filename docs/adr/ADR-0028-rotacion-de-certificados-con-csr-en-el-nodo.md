---
status: "proposed"
date: 2026-11-29
decision-makers: arquitecto de Spazia
consulted: seguridad, dev-core, dev-edge, dev-infra, qa
informed: tesista
---

# ADR-0028 · Rotación de certificados con CSR generado en el nodo y firma por el aprovisionador

Registra cómo se rota y se revoca el certificado X.509 de un nodo sin que la clave privada salga de él. Toca RG-07, INV-06, INV-12, D-07, §13.3 (rotación preventiva por tarea programada), FE-53, FE-54, ADR-0014 (y su enmienda de FE-52) y SPEC-027 (R1, R4–R7). No cambia el QUÉ.

## 1. Contexto

FE-54 pide avisar 30 días antes del vencimiento y §13.3 prevé la rotación preventiva; FE-53 pide que el certificado anterior quede revocado; RG-07 incluye la revocación como mitigación de un incidente. Restricciones: ADR-0014 deja al rol del núcleo sin `iot:Create*` ni `Attach*` (lo comprueba `IotLeastPrivilegeTest`) y su enmienda crea el aprovisionador `tesis-spazia-<entorno>-node-provisioner`, con rol propio, que hoy solo emite (`issue`) y adjunta (`attach_policy`). Un error deja al nodo sin conexión (INV-12). El IaC del plan de LOTE-F5-01 propone dar al rol del núcleo `CreateCertificateFromCsr`, `AttachPolicy`, `DetachPolicy`, `AttachThingPrincipal` y `DetachThingPrincipal`, lo que contradice ADR-0014.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | El nodo genera par EC P-256 y CSR; el núcleo valida la CSR e invoca al aprovisionador, que firma (`CreateCertificateFromCsr`) y adjunta; el nodo conecta con el nuevo y lo informa; el núcleo revoca el anterior (`UpdateCertificate`, permiso vigente) y el aprovisionador lo separa | La clave nunca sale del nodo; mantiene ADR-0014; reutiliza la vía del alta guiada | Flujo de varios pasos; el aprovisionador gana dos acciones |
| B | Igual que A, pero con los permisos de IoT en el rol del núcleo (lo que propone el IaC del plan) | Una invocación menos | Rompe ADR-0014 y `IotLeastPrivilegeTest`; el núcleo podría emitir certificados para cualquier cosa |
| C | `CreateKeysAndCertificate` en la nube y entrega de la clave al nodo | Simple | La clave privada viaja por la red y pasa por la nube: contra RG-07 |
| D | Aprovisionamiento por flota (*fleet provisioning*) con plantilla | Estándar de AWS | Requiere certificado de reclamo y plantilla; más superficie y otra ruta de identidad distinta del alta de FE-52 |
| E | No rotar (certificados de larga vida) | Cero trabajo | Deja FE-54 y §13.3 sin hacer; una fuga obliga a reemplazo manual |

## 3. Decisión

Opción A. Secuencia: (1) el núcleo crea `certificate_rotation` y un Job con `cert-rotation-job.v1`; (2) el nodo genera la clave en su directorio de certificados (permisos 0600) y publica `cert-csr.v1` con `subject_cn = node_id`; (3) el núcleo valida firma, algoritmo y CN (INV-06) e invoca al aprovisionador con la acción nueva `rotate_issue` (firma con `setAsActive = true`, `AttachPolicy` a `tesis-spazia-<entorno>-node` y `AttachThingPrincipal` a la cosa con ese UUID); (4) el núcleo publica `cert-issued.v1`; (5) el nodo abre una conexión nueva con el certificado nuevo y, ya conectado, publica el evento `certificate_rotated`; si no conecta, vuelve al anterior y sigue publicando (INV-12) y reporta el Job `FAILED`; (6) solo tras `certificate_rotated` el núcleo revoca el anterior con `UpdateCertificate` (`REVOKED`) e invoca la acción nueva `detach` (`DetachThingPrincipal` y `DetachPolicy`); en fallo o vencimiento del Job (30 min [SUPUESTO]) revoca y separa el nuevo. La baja (FE-53) usa los mismos pasos (6) sobre todos los certificados del nodo. Criterio ganador: RG-07 y ADR-0014 se cumplen a la vez con el menor cambio de IAM.

### 3.1 Formas de la invocación al aprovisionador

Invocación síncrona de la función; una respuesta con `functionError`, un estado distinto de 200 o sin los campos de la tabla es una falla.

| Acción | Entrada | Respuesta |
|---|---|---|
| `rotate_issue` | `{"action":"rotate_issue","nodeId":<uuid>,"csr":<PEM>}` | `{"certificateId":<64 hexadecimales>,"certificatePem":<PEM>}`; el certificado ya queda activo y adjunto a la política y a la cosa |
| `detach` | `{"action":"detach","nodeId":<uuid>,"certificateId":<64 hexadecimales>}` | `{"detached":true}` |

La respuesta no lleva la vigencia: el núcleo lee `not_before` y `not_after` del `certificatePem` (X.509 público). Se prefiere a añadir campos porque el certificado es la fuente de esas fechas. El núcleo revoca con `UpdateCertificate` antes de pedir `detach`; si `detach` falla, la operación se deshace y se reintenta, así que ambas llamadas deben admitir repetirse [NO VERIFICADO en la cuenta; se comprueba en LOTE-F5-08].

## 4. Consecuencias

- **Buenas.** La clave privada nunca existe fuera del nodo; el núcleo sigue sin emitir ni adjuntar; la revocación ocurre solo con prueba de conexión del nuevo, así que un fallo nunca deja al nodo sin certificado válido.
- **Malas.** El aprovisionador gana `iot:DetachThingPrincipal` (cosas `tesis-spazia` por UUID) y `iot:DetachPolicy` (política del nodo y `cert/*`); hay dos canales MQTT nuevos y un esquema de Job aparte; durante la ventana entre (3) y (6) hay dos certificados activos del mismo nodo (aceptado: ambos atados a la misma cosa).
- **Obligaciones.** El IaC de LOTE-F5-01 tarea 8 **no** amplía el rol del núcleo con `Create*`, `Attach*` ni `Detach*` (sigue con `UpdateCertificate` y `lambda:InvokeFunction`); amplía el aprovisionador y su prueba (`handler.py`: acciones `rotate_issue` y `detach`, validación de UUID, identificador de 64 hexadecimales y tamaño de CSR) y la política del nodo con los temas `.../csr` y `.../cert/issued` acotados por `${iot:Connection.Thing.ThingName}`. Contratos: `node-messaging` 1.3.0, `cert-rotation-job.v1`, `cert-csr.v1`, `cert-issued.v1`, tipo `certificate_rotated` en `event.v1`. Enmienda en ADR-0014 §8 al aceptarse esta ADR. Página `docs/guide/modules/devices.md`.

## 5. Mejor argumento en contra

«Cuatro saltos (Job, CSR, emisión, informe) multiplican los estados intermedios y los fallos posibles; dar los permisos al núcleo (opción B) simplifica y el núcleo ya puede revocar cualquier certificado.» Respuesta: la capacidad de revocar es de disponibilidad, la de emitir y adjuntar es de identidad; concentrar ambas en el núcleo convierte un compromiso de la instancia en suplantación de nodos. Los estados intermedios se acotan con `certificate_rotation` (una abierta por nodo) y con el vencimiento del Job; el emulador prueba los dos caminos. La respuesta es fuerte.

## 6. Condición de cambio

Se reabre si (a) `CreateCertificateFromCsr` o Jobs superan su límite del plan para la flota [NO VERIFICADO; lo mide el investigador de LOTE-F5-01], (b) se adopta una CA privada propia o *fleet provisioning*, (c) el nodo obtiene un elemento seguro (TPM) que cambie dónde vive la clave, o (d) una rotación real deja un nodo sin conexión. La reabre el arquitecto por `procesos/cambio.md`.

## 7. Verificación

- `IotLeastPrivilegeTest` en verde: el rol del núcleo sin `iot:Create*`, `Attach*` ni `Detach*`.
- Pruebas del aprovisionador (`rotate_issue`, `detach`) con cliente de IoT falso; entradas inválidas rechazadas.
- Emulador: rotación con éxito (anterior revocado después de `certificate_rotated`, nunca antes) y con fallo de conexión forzado (sigue publicando con el anterior; nuevo revocado); ningún mensaje publicado contiene `PRIVATE KEY` (SPEC-027 R5–R7).
- Prueba de módulo de la baja con el doble de IoT: `UpdateCertificate(REVOKED)` y `detach` por cada certificado (R1).
- Fila EV de FE-54 (rotación en un nodo real o emulado contra IoT Core en la ventana de LOTE-F5-08) y de FE-53.
