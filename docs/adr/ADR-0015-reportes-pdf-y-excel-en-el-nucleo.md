---
status: "proposed"
date: 2026-11-26
decision-makers: arquitecto de Spazia
consulted: implementador de reporting, verificador
informed: tesista
---

# ADR-0015 · Reportes en PDF y exportación a Excel generados en el núcleo con OpenPDF y fastexcel

Fija cómo el módulo `reporting` produce los reportes diarios y semanales en PDF (FE-49, RF-22) y las exportaciones en CSV y Excel (FE-48, RF-23). Toca D-02 (monolito modular), D-16 (planificador), D-18 (costo), INV-03 (valor ausente es null) y RNF-11 (≤ 100 USD/mes). No cambia el QUÉ: no lleva delta.

## 1. Contexto

F3 exige reportes con secciones elegibles, firma de descarga de 15 min y exportaciones cuyas cifras coinciden con la fuente. El núcleo corre en una sola instancia pequeña (D-18); un servicio aparte de maquetación o una función de nube añadiría costo y un salto de red. Las bibliotecas deben ser de licencia compatible, mantenidas y sin dependencias nativas.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | OpenPDF 3.0.6 y fastexcel 0.20.3 en el núcleo | API de alto nivel (tablas, párrafos); Excel por flujo con memoria acotada; licencias LGPL/MPL y Apache 2.0 | Gráficos se dibujan como imagen; dos dependencias nuevas |
| B | Apache PDFBox 3.0.8 y Apache POI 6.0.0 | Muy difundidas | PDFBox es de bajo nivel (más código de maquetación); POI carga el libro en memoria y pesa más |
| C | HTML a PDF con navegador sin interfaz en una función | Diseño con CSS | Costo y arranque en frío, otra superficie de despliegue |
| D | No cambiar: solo CSV | Sin dependencias | Incumple FE-49 y la opción Excel de FE-48 |

## 3. Decisión

Opción A. Gana por memoria acotada en la instancia del núcleo, coherencia con D-02 (todo en `reporting`) y costo nulo adicional. Cambian `backend/pom.xml` (propiedades `openpdf.version`, `fastexcel.version`), el contrato 1.6.0 (`ReportCreate.format` admite `xlsx`, `sections`, `kind=daily`; `GET /spaces/{space_id}/export`) y la migración `reporting/V202611261320`. Los archivos se guardan en el depósito de reportes y se descargan con URL firmada (`spazia.reports.*`).

## 4. Consecuencias

- **Buenas.** Un solo módulo genera, guarda y firma; la exportación escribe por flujo y respeta `export-max-rows` (422 al exceder).
- **Malas.** Los gráficos del PDF se renderizan como imagen en el servidor; la maquetación es código, no plantilla.
- **Obligaciones.** `docs/architecture/versions.md` (sección «Reportes y correo»), SPEC-002 adenda 1.6.0 y la SPEC de LOTE-F3-03.

## 5. Mejor argumento en contra

«POI es el estándar y lo conoce cualquier evaluador.» Respuesta: el criterio es el recurso de la instancia; fastexcel produce el mismo formato OOXML con memoria constante. Si se necesitara leer Excel, POI volvería a considerarse.

## 6. Condición de cambio

Reabrir si un reporte supera 30 s de generación o 256 MB de memoria MEDIDOS, si una biblioteca queda sin mantenimiento 12 meses o si cambia su licencia. La reabre el arquitecto.

## 7. Verificación

Pruebas de `reporting` (LOTE-F3-03): el CSV y el Excel de un rango reproducen las cifras de la fuente fila por fila, null se exporta vacío y nunca 0 (INV-03); un PDF con secciones elegidas contiene solo esas. `./mvnw -B -ntp verify` en verde; fila EV prevista en la compuerta F3.
