---
status: "proposed"
date: 2026-11-25
decision-makers: tesista
consulted: arquitecto, disenador-ui
informed: orquestador, qa
---

# ADR-0008 · Caché por clase de dato, flujo en vivo y gráficos diferidos en el cliente web

Registra las librerías estructurales del cliente y el comportamiento por clase de dato. Toca D-08, OC-03, RNF-03, X-19, SPEC-008 R8 a R11 y SPEC-004 §2.11 (presupuesto del paquete).

## 1. Contexto

D-08 pide que una sesión en reposo no consulte la API de forma periódica (OC-03: ≤ 3 peticiones por minuto) y que la interfaz refleje un cambio en ≤ 3 s (RNF-03). El cliente necesita caché con políticas distintas por clase de dato y un único flujo SSE con respaldo de sondeo. Los gráficos del panel (hasta 500 puntos, huecos reales) no caben con las herramientas de F0. Sin decisión, cada vista inventaría su propio sondeo.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | Estado propio con `fetch` y `useEffect` | Cero dependencias | Reimplementa caché, reintentos, deduplicación e invalidación; más código que probar |
| B | TanStack Query 5.108.4 (MIT) con políticas por clase | Caché, `retry`, invalidación por clave y escritura directa de la caché (`setQueryData`) listas; es lo que nombra D-08 | Dependencia nueva en el paquete inicial |
| C | SWR | Más pequeña | Sin invalidación por prefijo de clave tan precisa ni observadores sueltos para pruebas |

Gráficos (comparación completa en `retornos/disenador-ui-plan.md` §5, MEDIDO): uPlot 1.6.32 (MIT, 23,0 kB gzip, canvas, huecos nativos), d3 propio (19,4 kB, más código), Chart.js 4.6.2 (57,1 kB), Recharts (128,1 kB) y ECharts (179,5 kB) quedan descartados por peso.

## 3. Decisión

Opción B. Clases (`src/api/queries.ts`): estado actual (vigencia 30 s; lo escribe el evento `state` sin petición y, sin flujo, un sondeo cada 30 s con `If-None-Match`); series (vigencia de 5 min con ventana alineada a la rejilla de 5 min; el evento solo invalida las del espacio afectado, como mucho una vez por minuto; sin flujo, se revalidan al enfocar la ventana); catálogos (10 min). Reintentos: dos, con espera de 1 a 10 s, y ninguno en 4xx. El enfoque de ventana y la reconexión del navegador no consultan por sí solos.

Flujo (`src/live/stream.ts`): `EventSource` único; el navegador reanuda con `Last-Event-ID` y respeta `retry`; sin ningún evento durante 31 s (dos latidos de 15 s perdidos y margen) pasa a sondeo y vuelve a «en vivo» al llegar cualquier evento; `resync` relee el estado actual y las series activas; si el flujo se cierra del todo se reabre a los 5 s y, como una conexión nueva no puede enviar `Last-Event-ID`, se relee el estado. Modos visibles: en vivo, sondeo, sin conexión.

Gráficos: uPlot 1.6.32 cargado con `import()` por ruta (fuera del paquete inicial, SPEC-004 §2.11), con envoltorio de un archivo sustituible; se agrega a `package.json` en la tarea del panel. Plan B: SVG propio con d3-shape.

## 4. Consecuencias

- **Buenas.** Una sola política de datos, probada con reloj falso; reposo con flujo activo = 0 peticiones, con flujo caído ≈ 2 por minuto por espacio abierto (MEDIDO en prueba).
- **Malas.** TanStack Query suma peso al paquete inicial (se mide con `npm run budget`); uPlot se mantiene poco; el canvas exige tabla accesible equivalente.
- **Obligaciones.** `npm audit` sin altas (0 vulnerabilidades al 2026-11-25, MEDIDO); versiones exactas en `docs/architecture/versions.md`; las vistas leen el estado solo por estos ganchos.

## 5. Mejor argumento en contra

«Una librería de caché es excesiva para un panel.» Respuesta: las invalidaciones por espacio, los reintentos y la escritura directa desde el flujo son justo lo que D-08 exige, y escribirlos a mano multiplica las pruebas.

## 6. Condición de cambio

Si el paquete inicial supera SPEC-004 §2.11 por esta librería, se difiere su carga por ruta; si uPlot no cabe diferido o pierde mantenimiento, se pasa al plan B.
