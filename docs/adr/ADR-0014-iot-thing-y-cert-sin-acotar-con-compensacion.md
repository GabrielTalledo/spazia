---
status: "proposed"
date: 2026-11-26
decision-makers: arquitecto de Spazia
consulted: dev-infra, seguridad
informed: tesista
---

# ADR-0014 · `thing/*` y `cert/*` del rol del núcleo: imposibilidad de acotar y compensación

Responde a AUD-F1-13 y DPR-013. Toca D-13 (mínimo privilegio), INV-06 (el nodo se identifica por el nombre de su *thing*) y RNF-12.

## 1. Contexto

El rol de la instancia del núcleo (`environment/iam.tf`) tiene `iot:UpdateThingShadow`, `iot:GetThingShadow` y `iot:ListThingPrincipals` sobre `thing/*`, e `iot:UpdateCertificate` sobre `cert/*`. Con esa última el núcleo podría desactivar cualquier certificado de la cuenta.

## 2. Hallazgo

- Los *things* se llaman por UUID del nodo (INV-06): no admiten un prefijo `tesis-spazia-*`; cambiar el nombre exige reaprovisionar los nodos y la columna `node.thing_name`.
- La documentación de IoT limita las condiciones por etiqueta a los recursos etiquetables (grupos de *things*, tipos, reglas, trabajos y perfiles de seguridad); ni los *things* ni los certificados aparecen. Por tanto `aws:ResourceTag` no sirve para estas acciones (fuente: guía de IoT, «Using tags with IAM policies», consultada con Context7 el 2026-11-26; [NO VERIFICADO] contra una llamada real).

## 3. Decisión

No se acota el recurso. Se compensa con detección: una regla de EventBridge (`persistent/iot_audit.tf`) avisa al tema de avisos de todo `UpdateCertificate` cuyo `userIdentity.arn` no sea una sesión del rol del núcleo. El permiso se mantiene sin `iot:Create*`, `Attach*` ni `Delete*`, y los certificados no se pueden borrar por el límite de permisos.

## 4. Consecuencias

- **Buenas.** Un uso indebido de `UpdateCertificate` fuera del núcleo no pasa en silencio; no se toca el aprovisionamiento.
- **Malas.** Un uso indebido desde el propio núcleo no se detecta por esta regla (el núcleo ya tiene ese permiso por diseño, RNF-12); el riesgo residual es la desactivación de certificados, recuperable reactivándolos.
- **Obligaciones.** Ninguna otra clase de recurso nueva.

## 5. Mejor argumento en contra

«Un permiso que no se puede acotar debería quitarse». Respuesta: el corte de un nodo comprometido (RNF-12) lo ejecuta el núcleo; quitarlo obligaría a hacerlo a mano.

## 6. Condición de cambio

Reabrir si el aprovisionamiento pasa a nombres con prefijo, o si IoT admite etiquetas en *things* y certificados con condición.

## 7. Verificación

- `tofu test` de `persistent` (regla y objetivo existentes; el patrón excluye al rol del núcleo).
- [NO VERIFICADO] disparo real: tras el `apply`, `UpdateCertificate` con el rol de despliegue sobre un certificado de prueba debería producir el aviso.
