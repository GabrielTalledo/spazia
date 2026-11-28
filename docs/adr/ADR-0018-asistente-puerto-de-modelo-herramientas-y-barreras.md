---
status: "proposed"
date: 2026-11-27
decision-makers: arquitecto de Spazia
consulted: implementador de assistant, seguridad, qa
informed: tesista
---

# ADR-0018 · Asistente con puerto de modelo propio, herramientas tipadas del servidor y cuatro barreras en capas

Fija cómo `assistant` habla con el modelo, cómo ejecuta herramientas y cómo se defiende de entradas hostiles. Toca D-10 (modelo, ciclo de 3 pasos × 4 llamadas, verificador, gráfico declarativo, modo sin IA), D-11 (autorización), INV-05, INV-09, RF-17, RNF-19, PV-08 (SD-16) y el marco OWASP LLM Top 10 2025. Especificación: SPEC-019 y SPEC-020. No cambia el QUÉ: no lleva delta.

## 1. Contexto

D-10 elige un modelo pequeño (Haiku 5.5, AA-07) por API directa detrás de un puerto, con modo sin IA obligatorio. El prototipo demostró que las herramientas con cifras verificadas funcionan (28/28 consultas válidas y 0/31 ataques, MEDIDO con datos sintéticos), pero dejó defectos: dependencia directa del proveedor (X-20), texto libre de herramientas sin enmascarar (X-23), verificador que rechazaba horas redondas y la fecha actual (X-27). F4 debe pasar PV-08 con dos modelos, lo que exige que el modelo sea intercambiable sin tocar herramientas ni barreras. Si no se decide ahora, LOTE-F4-02 acoplaría el SDK del proveedor a todo el módulo.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | SDK oficial del proveedor usado en todo el módulo | Menos código propio | Acopla barreras y pruebas al proveedor; PV-08 con dos modelos exige reescritura; peso de dependencias |
| B | Biblioteca de orquestación genérica (cadenas y agentes) | Herramientas y memoria «gratis» | Bucle opaco, difícil de acotar a 3 × 4; agrega superficie (LLM06); difícil de explicar en la tesis |
| C | Puerto propio `ModelPort` (petición y respuesta mínimas con bloques de texto, uso de herramienta y salida) con un adaptador HTTP del JDK por proveedor; bucle, herramientas y barreras propios | Bucle explícito y acotado; pruebas con `FakeModelPort`; cambiar de modelo = otro adaptador; sin dependencias nuevas | Más código propio (adaptador, *streaming*, reintentos) |
| D | Sin IA (solo consultas guiadas) | Cero costo y riesgo | Incumple RF-17 y D-10 |

## 3. Decisión

Opción C. El bucle de `assistant/internal/chat` hace a lo sumo 3 pasos con a lo sumo 4 herramientas por paso; las herramientas (T-01..T-16, T-18, T-19) son clases del servidor que llaman a servicios públicos del módulo dueño con la identidad del usuario, nunca SQL generado. Las barreras se aplican en este orden: (1) filtro previo sin modelo (longitud, patrones versionados, tasa); (2) clasificación de intención y alcance (rechaza lo ajeno a los espacios o a la operación); (3) autorización en cada herramienta (rol, espacio, alcance; 403/404 según DLT-037); (4) validación de salida (cada cifra contra los resultados del turno, sin enlaces activos ni imágenes, sin datos personales, gráfico solo construido en el servidor y validado contra `chart-spec.v1`). El texto libre que devuelven las herramientas se entrega delimitado, truncado y enmascarado. El `result_id` es aleatorio y queda ligado al usuario y a la conversación en `ai_tool_result`. El modo sin IA reutiliza las mismas herramientas como consultas guiadas. La narración de reportes y del parte diario usa el mismo puerto y el mismo verificador, expuesta a `reporting` por el SPI `reporting.ReportNarrator` para no crear un ciclo de módulos.

Cambian: `assistant/internal/{chat,tools,guard,verify,model,guided,narration}`, el contrato del asistente (SPEC-019 y SPEC-020) y la dependencia permitida `assistant → identity` (interruptores).

## 4. Consecuencias

- **Buenas.** El bucle es corto, explicable y medible; PV-08 corre con dos modelos cambiando solo el adaptador; las pruebas de barreras no gastan presupuesto; mapeo directo a LLM01, 02, 05, 06, 07, 09 y 10.
- **Malas.** El adaptador HTTP y el *streaming* son propios y hay que probarlos contra un servidor local; el clasificador de alcance puede dar falsos positivos (11,9 % en el prototipo, MEDIDO) que se ajustan con datos, nunca relajando el criterio.
- **Obligaciones.** `docs/architecture/modules.md` y `package-info.java` de `assistant` con `identity`; `docs/guide/` del módulo; versión de *prompt* registrada en cada pregunta; `tools.v1.json` comparado contra los esquemas `Tool*` del OpenAPI en una prueba.

## 5. Mejor argumento en contra

«Un SDK oficial ya resuelve *streaming*, reintentos y uso de herramientas; escribir un adaptador propio es reinventar y agrega defectos.» Respuesta: el SDK seguiría detrás del puerto si conviniera; lo que se evita es que el resto del módulo dependa de sus tipos. El adaptador propio cubre solo lo que D-10 usa (una llamada sin *streaming* de *tokens* al cliente, porque la salida se valida antes de mostrarse), y el JDK trae cliente HTTP. El riesgo residual es mantener el formato del proveedor al día; se mitiga con la prueba contra un servidor local grabado.

## 6. Condición de cambio

Se reabre si PV-08 no alcanza herramientas correctas ≥ 90 % o cifras correctas ≥ 95 % con ambos modelos por limitaciones del bucle de 3 pasos, si los falsos positivos de la capa 2 superan 10 % tras ajustar el conjunto, o si el proveedor cambia su API de forma incompatible. La reabre el arquitecto con la evidencia de PV-08.

## 7. Verificación

`./mvnw -B -ntp verify` con `ModularityTest`, `ChatLoopTest`, `ToolAuthorizationMatrixTest`, `GuardLayersTest`, `FreeTextMaskingTest`, `FigureVerifierTest`, `RenderChartTest` y `HttpModelAdapterTest` (SPEC-019 y SPEC-020); CP-36 con el proveedor inaccesible; PV-08 en LOTE-F4-08 con la regla única de decisión de SD-16.
