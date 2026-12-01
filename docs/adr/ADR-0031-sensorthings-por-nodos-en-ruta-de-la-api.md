---
status: "proposed"
date: 2026-11-30
decision-makers: arquitecto de Spazia
consulted: dev-core
informed: tesista
---

# ADR-0031 · OGC SensorThings 1.1 de solo lectura en `/api/sta/v1.1`, con los nodos como Things

## 1. Contexto

[ADR-0026](ADR-0026-fachada-sensorthings-solo-lectura.md) publicó una fachada de solo lectura en `/sensorthings/v1.1` donde cada `Thing` es un espacio. El cambio CAMBIO-019 pide que un tercero pueda recorrer los **nodos** como Things, junto a las demás rutas de la API, sin romper a quien ya use la fachada ni exponer identificadores de dispositivo. El estándar es OGC SensorThings API 1.1, documento 18-088 (<https://www.ogc.org/standard/sensorthings/>); ITU-T Y.4473 (08/2020) lo adopta como recomendación (<https://www.itu.int/ITU-T/recommendations/rec.aspx?rec=14375>).

## 2. Opciones consideradas

| Opción | Descripción | A favor | En contra |
|---|---|---|---|
| A · Sin cambio | Se mantiene solo la fachada de ADR-0026 | Ninguna superficie nueva | El nodo no aparece como cosa observadora |
| B · FIWARE NGSI-LD (ETSI GS CIM 009; V1.1.1 de 2019 según la referencia de la UIT, versión vigente [NO VERIFICADO]) | Entidades con contexto en JSON-LD, normalmente con un intermediario de contexto | Extendido en proyectos de ciudades inteligentes; admite suscripciones | Otro modelo de información y, con intermediario, otro servicio y almacén que operar (RNF-11); no reutiliza la fachada existente |
| C · Cambiar el modelo de `/sensorthings/v1.1` | La misma ruta pasa a tener nodos como Things | Una sola ruta | Cambio incompatible para sus consumidores y para su contrato |
| D · Ruta nueva `/api/sta/v1.1` sobre el mismo motor | Things = nodos asignados, Locations = espacios; misma clave, ámbito, cuota e interruptor | Aditivo; sin datos ni reglas de acceso nuevas; la ruta anterior no cambia | Dos vistas del mismo estándar que documentar y probar |

## 3. Decisión

Se elige **D**. `StaController` atiende el documento raíz y las rutas bajo `/api/sta/v1.1` delegando en el motor de la fachada. `Thing` = nodo con asignación vigente en un espacio del ámbito de la clave, con identificador opaco (SHA-256 truncado del identificador interno) y nombre «Nodo N», correlativo entre los espacios de la clave (hay un nodo por espacio, D-04; N puede cambiar si cambia el ámbito). Los `Datastream` son los agregados horarios del espacio, enlazados a su nodo; si el espacio no tiene nodo, no hay enlace y el espacio aparece en `Locations`, no en `Things`. El interruptor `sensorthings_facade` gobierna ambas rutas: apagado, 404; sin clave, 401; escritura, 405. ADR-0026 sigue vigente; esta decisión la complementa y no la reemplaza.

## 4. Consecuencias

**Buenas.**
- Un cliente del estándar navega de Things a Datastreams y Observations con la clave de la API pública.
- No salen el identificador, el nombre ni el certificado del dispositivo.

**Malas.**
- Sigue siendo un subconjunto: sin escritura, sin MQTT y sin prueba de conformidad OGC ([NO VERIFICADO]).
- El identificador opaco es un resumen sin clave secreta: quien ya conozca el identificador interno puede relacionarlo.

**Obligaciones.**
- Declarar el documento raíz en `contracts/openapi/sensorthings.openapi.yaml`.
- Decidir si `/api/sta/*` entra en las rutas estrictas del cortafuegos web (`waf_strict_paths` incluye hoy `/sensorthings/*`).

## 5. Mejor argumento en contra

Dos rutas con significados distintos de `Thing` confunden a un integrador. Se responde que la ruta anterior conserva su contrato, que el contrato declara la diferencia y que ambas se apagan con un solo interruptor. Si no hay consumidores de la fachada anterior, podrá retirarse con su propia decisión.

## 6. Condición de cambio

Se reabre si un socio institucional exige NGSI-LD, conformidad certificada o MQTT; si un espacio pasa a tener más de un nodo (cambian la numeración y el enlace de los Datastreams); o si se decide retirar una de las dos rutas.

## 7. Verificación

- Pruebas del módulo `integration` y de fronteras: 43 sin fallas (MEDIDO, local, 2026-11-30, retorno de implementación; fila de evidencia EV-142 por completar).
- `GET /api/sta/v1.1/Things?$expand=Locations&$top=1` con clave y sin ella, y `POST` (405), en la nube: [NO VERIFICADO].
