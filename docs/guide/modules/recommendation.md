# Módulo `recommendation`

**Estado.** Implementado en LOTE-F2-05 (reglas versionadas y consejos por espacio, FE-72). Los textos editables viven en la migración `V202611261210`.

## 1. Responsabilidad
Recomendaciones de horario y condiciones por reglas con norma y sus textos. Fuente: 03 §6. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
API pública: interfaz con nombre `recommendation :: query` ([`RecommendationQuery`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/recommendation/api/query/RecommendationQuery.java), LOTE-F4-02), que entrega los consejos vigentes de un espacio a la herramienta del asistente con el texto propio del espacio cuando no usa marcadores; la implementación está en `recommendation/internal/`. Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `space`, `telemetry`, `occupancy`, `booking`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`recommendation_text` (textos editables por espacio y código, `V202611261210`); las reglas y sus normas están en el código, versionadas.

## 4. Eventos
No publica ni consume eventos; ofrece la condición esperada a `booking` por el puerto `ExpectedConditionSource`. Relaciones: `docs/architecture/c4-components.md`.

## 5. Invariantes que protege
Protege que toda recomendación cite la regla y la norma que la produce.

## 6. Pruebas
`RecommendationRulesTest`, `RecommendationTextsApiTest`, `TextTemplateTest` y `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); 03 §6. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

## 4. F2 · Consejos por reglas con norma
**Qué hace.** `RecommendationRules` define reglas versionadas: protección solar según el IUV de la OMS y la Ley 30102 (RS-05), e hidratación y sombra según el índice de calor. Cada regla declara su versión y su fuente. `RecommendationController` sirve el consejo vigente de un espacio y `HourlyExpectedCondition` entrega la condición esperada por hora al módulo `booking` (puerto `ExpectedConditionSource`).
**Por qué.** Reglas con norma citada son explicables y verificables; no hay modelo opaco.
**Tablas.** `V202611261210__recommendation_text.sql`: textos por defecto, editables por espacio.
**Invariante.** Sin dato, el componente no cuenta; nunca se interpreta como cero (INV-03).

## Preguntas de defensa
1. **¿De dónde sale cada consejo?** De una regla con versión y fuente (OMS, Ley 30102, índice de calor); el texto se edita por espacio sin cambiar la regla.
2. **¿Por qué `recommendation` conoce a `booking`?** Solo para mostrar la condición esperada en la hora reservada, por un puerto; la dependencia está declarada y CP-03 la verifica.

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/recommendation/`.

## F3 · Textos editables con variables (FE-109)
Los textos por espacio se aplican sin desplegar. Al guardar, `TextTemplate.unknownVariables` rechaza con 422 las variables no disponibles; al responder, `TextTemplate.render` sustituye `{iuv}`, `{temperatura}` y `{humedad}` con la última lectura, o con «—» si falta (INV-03). Antes solo se sustituían las dos primeras.

Pregunta de defensa (F4): **¿el asistente puede dar un consejo distinto del de la pantalla?** `RecommendationQuery` declara las mismas reglas de protección solar e hidratación que la vista y usa solo lecturas de los últimos 15 min; el modelo redacta sobre ese resultado. Como la consulta no invoca a `RecommendationRules` sino que replica sus umbrales, una divergencia futura es un riesgo conocido que conviene cubrir con una prueba común.

Pregunta de defensa: **¿por qué validar las variables al guardar y no al mostrar?** Para que un texto mal escrito no llegue nunca al usuario como `{xyz}`: el error se corrige en quien edita, no en quien lee.

## CAMBIO-020 · La humedad entra en las recomendaciones
Las recomendaciones, el asistente y la condición esperada por hora pedían una variable `humidity` que no existe; ahora leen `relative_humidity`, el código del catálogo, así que la humedad sube la categoría del índice de calor como indica la norma. La prueba `RecommendationQueryTest` falla si el código vuelve a divergir.

## CAMBIO-019 · Aviso de lluvia probable (mejora 12)
**Qué hace y por qué.** Si el espacio tiene el pronóstico activo, no es cerrado y una hora futura alcanza el umbral, la lista de consejos añade «Lluvia probable a las HH:MM» (código `rain_expected`, nivel `caution`, hora local), para elegir otro horario o una zona techada ([`RecommendationController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/recommendation/internal/RecommendationController.java)).
**Frontera.** Consulta `space.SpaceWeatherQuery`; no llama a la fuente externa ni lee tablas ajenas. Sin tablas ni eventos nuevos.
**Límite.** Este consejo no cita norma: nace de un umbral configurable sobre un pronóstico (ESTIMADO) y su texto no es editable por espacio. Marcos, fuente e indicadores (ningún IND cambia): [`space.md`](space.md).

```mermaid
flowchart LR
  A[Pedido de consejos] --> B{Pronóstico con aviso y espacio no cerrado}
  B -- sí --> C[Añade lluvia probable]
  B -- no --> D[Solo consejos por reglas]
```

**Configuración.** Espacios > pronóstico > umbral de lluvia.

**Preguntas de defensa.**
1. **¿Por qué no aparece en un espacio cerrado?** La lluvia no afecta su uso.
2. **¿Es una recomendación normativa?** No; se distingue de las reglas con norma porque depende de un umbral propio.
3. **¿Y si la fuente falla?** Ese consejo se omite y los demás se entregan.

## CAMBIO-021 · Condición por variable y «Ahora»
`HourlyExpectedCondition` devuelve, además del nivel combinado, cada variable habilitada (índice UV, temperatura y humedad relativa) con el valor esperado de la hora menos favorable, su nivel y, para la humedad, su categoría (menos de 30 % seca, hasta 70 % confortable, desde 70 % húmeda; orientativo). Cada variable exige sus propios 28 días y solo esas entran en el conjunto. Un espacio cerrado no informa índice UV. Los valores vigentes salen de `shared.LiveStateSource`, la misma lectura del mapa: un dato vencido llega nulo.
