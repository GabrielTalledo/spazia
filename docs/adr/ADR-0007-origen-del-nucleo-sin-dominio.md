---
status: "proposed"
date: 2026-11-25
decision-makers: tesista
consulted: arquitecto, dev-infra
informed: orquestador, qa
---

# ADR-0007 · Origen del núcleo por IP elástica y HTTP restringido mientras falte el dominio

Registra cómo la CDN alcanza al núcleo antes de AA-04. Toca D-13, INV-14, SD-12 y AA-04. El puerto 80 transitorio se aparta de D-13 («443 desde la lista de prefijos»), así que va con un delta propuesto.

## 1. Contexto

D-13 pide un origen HTTPS con certificado ACME por DNS-01 en Route 53 y un registro de TTL 60 s; sin dominio (AA-04 abierta) no hay certificado válido para el origen. La web por la CDN sí funciona con el certificado propio de la CDN. El reemplazo de la instancia cambia su IP pública.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | No cambiar: esperar AA-04 para crear el entorno | Cumple D-13 literal | Bloquea F1 entero por una compra |
| B | IP elástica del entorno asociada al arrancar; origen HTTP:80 solo desde la lista de prefijos y cabecera secreta; con AA-04, registro hacia la IP y paso a 443 | Mismo costo de IPv4 (D-13 lo dice); sobrevive al reemplazo; la instancia no reescribe DNS | La cabecera viaja sin cifrar entre la CDN y el origen hasta AA-04 |
| C | Certificado autofirmado en el origen | Cifra el tramo | La CDN rechaza orígenes con certificado no válido [paso 2, documentación oficial] |

## 3. Decisión

Opción B. Criterios: no bloquear F1 (peso 3), INV-14 se mantiene por la lista de prefijos y el 403 sin cabecera (peso 3), costo igual (peso 2). Con AA-04 se crea el registro TTL 60 s hacia la IP y se retira el puerto 80.

## 4. Consecuencias

- **Buenas.** El entorno funciona sin dominio; el reemplazo no exige tocar la CDN.
- **Malas.** Tramo CDN-origen sin TLS hasta AA-04 [riesgo temporal]; la IP elástica se cobra mientras el entorno está encendido.
- **Obligaciones.** SPEC-007 R14, R17, R30 y R33; rol de la instancia con `AssociateAddress` acotado a su IP.

## 5. Mejor argumento en contra

«Un secreto en claro por Internet puede interceptarse y abrir el origen.» Respuesta: solo la CDN llega al puerto y se rotan dos valores; la respuesta es aceptable solo como transitoria, por eso el delta lleva plazo: AA-04.

## 6. Condición de cambio

AA-04 cerrada (se aplica R33) o un hallazgo de seguridad sobre el tramo. La reabre el orquestador.

## 7. Verificación

`tofu test` de las reglas del grupo; desde la instancia, 403 sin cabecera; desde Internet, la IP no responde (EV de INV-14).
