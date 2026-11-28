---
status: "proposed"
date: 2026-11-27
decision-makers: arquitecto de Spazia
consulted: seguridad, dev-edge, dev-infra
informed: tesista
---

# ADR-0022 · Manifiesto Ed25519 con contador monótono y despliegue canario por IoT Jobs

Fija cómo se firma, verifica y despliega un modelo o una versión del agente sin dejar nodos sin publicar. Toca FE-64, FE-65, RF-21, D-07, D-26, D-13, INV-12, CP-38 y PV-14, y concreta AA-08 (par del tesista). Detalle en SPEC-023. No cambia el QUÉ: no lleva delta.

## 1. Contexto

D-07 ya fija que el artefacto viaja por *Jobs* con URL prefirmada, que el documento lleva solo metadatos y que el nodo usa dos ranuras con prueba de humo. Falta decidir qué cubre exactamente la firma, cómo se impide reinstalar una versión antigua válida, cómo se revierte sin volver a firmar y dónde vive la clave privada. PV-14 exige rechazar una firma inválida con *hash* correcto, una versión antigua firmada, un manifiesto de otro tipo y un trabajo tomado tras vencer la URL.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A. Manifiesto JSON canónico (JCS) firmado con Ed25519 por el tesista fuera de la nube; contador monótono por tipo; reversión solo al `previous` local | Firma de un manifiesto, no del archivo | Clave fuera del alcance del núcleo; manifiesto pequeño y legible; rechazo de versiones antiguas; reversión en un paso sin firma nueva | Firmar es un paso manual del tesista |
| B. Firma de código de AWS (Signer) con KMS | Servicio gestionado | Rotación y auditoría gestionadas | La clave vive en la cuenta que también despliega: un compromiso del núcleo firma; costo de KMS; menos explicable |
| C. Solo SHA-256 en el documento del trabajo | Integridad sin firma | Simple | Quien controle el núcleo despliega cualquier cosa; no pasa PV-14 |
| D. Firma separada por artefacto (sigstore/minisign) | Herramienta estándar | Ecosistema maduro | No cubre destino ni contador; dependencia adicional en el nodo |

## 3. Decisión

Se elige **A**. El manifiesto `model-manifest.v1` cubre tipo, nombre, versión, formato, tamaño, SHA-256, versión mínima del agente, destino (`env:<entorno>` o `node:<id>`), contador e instante de emisión; se serializa con JCS (RFC 8785) y se firma con Ed25519 (RFC 8032) mediante `scripts/sign-model.py` en el equipo del tesista. La clave pública vive en el repositorio y en `/tesis-spazia/prod/model-signing/public-key`; la privada nunca entra en la nube, la CI ni el chat. El núcleo verifica la firma antes de aceptarla y la base impide aprobar sin firma verificada, métricas y artefacto verificado. El nodo guarda `highest_counter` por tipo y rechaza todo contador no mayor; la operación del trabajo debe concordar con el tipo del manifiesto. La reversión (`rollback_model`) solo acepta el manifiesto registrado como `previous` y no baja el contador. El despliegue crea un trabajo al canario y, si queda sano, otro al resto con aborto al fallar ≥ 10 % de las ejecuciones. El nodo vuelve solo a la versión anterior si el servicio no publica en 120 s.

## 4. Consecuencias

- Positivas: un compromiso del núcleo no basta para ejecutar código nuevo en el borde; INV-12 queda cubierto por ranuras, humo y retorno automático; la monografía puede explicar cada campo firmado.
- Negativas: cada versión exige un paso manual de firma; perder la clave privada obliga a reaprovisionar la pública en los nodos.
- Neutras: el modelo del nodo emulado previo a F4 queda registrado sin firma (DAT-06, restricción `NOT VALID`) y no puede volver a aprobarse sin cumplir la regla.

## 5. Mejor argumento en contra

La reversión al `previous` sin elevar el contador permite que un núcleo comprometido fuerce el regreso a la versión inmediatamente anterior. Se acepta porque esa versión fue firmada y aprobada, el regreso es de un solo paso y la alternativa (firmar cada reversión) rompe FE-65 «reversión en un paso».

## 6. Condición de cambio

Si se suman más firmantes o nodos de terceros, se pasa a un conjunto de claves con identificador en el manifiesto (`kid`) y a KMS con aprobación de dos personas; el formato v1 se conserva para los nodos existentes.

## 7. Verificación

PV-14 (cinco rechazos con su código en el emulador y el nodo doméstico), CP-38 (modelo firmado que no arranca y retorno automático sin perder más de 2 ciclos), prueba de la restricción `ck_model_version_approved` y de `scripts/sign-model.py` con un par efímero.
