---
status: "proposed"
date: 2026-11-29
decision-makers: arquitecto de Spazia
consulted: seguridad, dev-core, dev-infra, qa
informed: tesista
---

# ADR-0029 · Datos abiertos agregados a una hora o más con supresión de celdas pequeñas (k = 5)

## 1. Contexto

FE-90 (`admin`, N3) pide publicar datos abiertos con el criterio «Sin datos personales; agregación ≥ 1 h». D-23 ya define una API pública de solo lectura y agregada con clave por cliente. La decisión DPR-067 dejó como supuesto la supresión de celdas con k = 5. Restricciones:

- INV-07: no se guardan imágenes; la ocupación es un conteo, pero un conteo pequeño en una hora y un lugar concretos puede señalar a personas (por ejemplo, una sola persona que entrena cada mañana).
- Las reservas, sus titulares y los nodos son datos personales u operativos y no se publican.
- Solo los espacios con `public_data_enabled` exponen datos (API pública vigente).
- RNF-11: el tráfico anónimo no debe disparar costos.

Hay que decidir qué granularidad, qué protección de celdas y qué forma de acceso.

## 2. Opciones consideradas

| Opción | Descripción | A favor | En contra |
|---|---|---|---|
| A · Sin cambio | Los integradores usan la API pública con clave | Ningún riesgo nuevo | FE-90 sin cumplir; «datos abiertos» con registro previo no es apertura |
| B · Agregados ≥ 1 h sin supresión | Publicar medias horarias tal cual | Simple; máximo detalle | Conteos de 1 a 4 personas por hora pueden reidentificar hábitos |
| C · Agregados ≥ 1 h con supresión k = 5 | Celdas de ocupación con conteo entre 1 y k − 1 y celdas ambientales con menos de k minutos de datos salen nulas con `suppressed=true`; acceso sin clave, caché pública de 1 h, límite por IP | Protege celdas pequeñas con una regla simple y explicable; marca la supresión en vez de ocultarla; costo acotado | Pierde detalle en horas de baja afluencia; k = 5 es convencional, no derivado de un análisis de riesgo propio |
| D · Privacidad diferencial (ruido calibrado) | Añadir ruido de Laplace a cada celda | Garantía formal | Complejidad y explicabilidad pobres para el público objetivo; valores no coinciden con la plataforma |

## 3. Decisión

Se elige **C**. Granularidad `hour` o `day` (nunca menor); `k_min` ≥ 5 con valor por omisión 5 [SUPUESTO, DPR-067], fijado por conjunto y validado en la base (`CHECK (k_min >= 5)`). La supresión se aplica en `reporting` (puerto `reporting.api.OpenData`), no en la capa web, para que ninguna ruta pueda saltarla. Los conjuntos los crea y publica `admin` (`open_dataset`, estados `draft`, `published`, `withdrawn`), solo sobre espacios con `public_data_enabled`, sin reservas, personas, nodos, identificadores de dispositivo ni texto libre. Se sirven sin clave en `public-api` 1.2.0 (`/api/public/v1/open-data/datasets/**`), en JSON y CSV, con licencia CC BY 4.0 [SUPUESTO], `Cache-Control: public, max-age=3600`, tope de 366 días por consulta y 60 solicitudes por minuto por IP [SUPUESTO]; el interruptor `public_api` apagado devuelve 503 como el resto de la API pública. Un `0` de ocupación se publica (no identifica a nadie).

## 4. Consecuencias

**Buenas.**
- FE-90 se cumple con una regla de privacidad verificable y declarada en cada fila.
- No se copian datos: las filas salen de los agregados horarios vigentes.
- El costo del tráfico anónimo queda acotado por la caché y el límite por IP.

**Malas.**
- Horas de baja afluencia aparecen suprimidas; los análisis externos deben tratar `suppressed`.
- Combinando un conjunto diario y uno horario podría inferirse una celda suprimida por diferencia (ataque de diferenciación); se mitiga publicando un solo nivel de granularidad por espacio y tipo [SUPUESTO], que valida `createOpenDataset`.

**Obligaciones.**
- Contrato `public-api` 1.2.0 y operaciones de administración en `spazia-api` 1.16.0 (LOTE-F5-01).
- Aviso de privacidad actualizado con la existencia de datos abiertos y su regla.
- El límite por IP se configura en el borde (IaC) en el mismo lote.

## 5. Mejor argumento en contra

k = 5 es un umbral tomado de la práctica estadística oficial, no de un análisis de riesgo del piloto, y la supresión simple no resiste ataques de diferenciación entre conjuntos; la privacidad diferencial (opción D) daría una garantía formal. Se responde que los datos ya son agregados de conteo sin identidad, que la regla «un solo nivel por espacio y tipo» elimina la diferenciación evidente, y que la explicabilidad ante el público y el jurado pesa más que una garantía formal difícil de comunicar.

## 6. Condición de cambio

Se reabre si una revisión de privacidad o la normativa peruana de datos personales (Ley 29733 y su reglamento) exige otro umbral, si un usuario reporta reidentificación, o si se piden granularidades mixtas; entonces se evalúa D o un k mayor por `procesos/cambio.md`.

## 7. Verificación

- Prueba de `reporting`: con k = 5, una celda de 3 personas sale nula con `suppressed=true` y una de 12 vale 12; una celda ambiental con 4 minutos sale suprimida (SPEC-030 R18).
- Prueba de contrato: publicar con granularidad de 15 min o k = 3 → 400; dos granularidades para el mismo espacio y tipo → 422 (R17).
- Prueba de borde: 61.ª solicitud por IP en un minuto → 429 (R19).
- Revisión de `seguridad`: ninguna columna de reserva, persona o nodo en `OpenDatasetRow`.
- Evidencia EV de FE-90 en LOTE-F5-08.
