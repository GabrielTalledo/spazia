---
status: "proposed"
date: 2026-11-26
decision-makers: arquitecto de Spazia
consulted: frontend, diseño de interfaz
informed: tesista
---

# ADR-0012 · Mapa base vectorial con respaldo ráster sobre Leaflet y capas por polígono

Registra cómo se dibujan el mapa base y las capas de calor del espacio (ocupación, temperatura, humedad, UV). Toca D-15 (Leaflet), SD-02 (capas del mapa), RF-14 (histéresis de ocupación), DLT-040 (presupuesto de `/panel`) y el contrato 1.5.0 (`MapLayer`, `MapBand`, `SeverityLevel`). Mantiene D-15, por lo que no hace falta delta.

## 1. Contexto

SD-02 pide capas por variable con bandas configurables por el operador. D-15 fija Leaflet. El mapa base ráster actual se ve pobre en pantallas de alta densidad y el presupuesto de `/panel` es ≤ 135 kB de JS (DLT-040). Las capas de calor por interpolación de píxeles exigen WebGL o lienzos grandes y no son accesibles.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | No cambiar nada: teselas ráster y marcadores | Cero trabajo | Sin capas de SD-02; aspecto pobre |
| B | Leaflet + capa base vectorial compatible + respaldo ráster obligatorio; capas como relleno de polígonos por banda | Respeta D-15; accesible (cada polígono tiene valor y nivel); sin WebGL | Requiere un proveedor de teselas vectoriales gratuito |
| C | Mapa de calor por interpolación en lienzo | Aspecto de «calor» continuo | Inventa valores entre sensores; no accesible; costoso en CPU |
| D | Cambiar a una biblioteca de mapas con WebGL | Vector nativo | Rompe D-15; ya descartada en el plan de F2 por peso y WebGL |

## 3. Decisión

Se elige **B**. El mapa base usa una capa vectorial compatible con Leaflet y, si falla la carga o el navegador no la soporta, cae a teselas ráster (respaldo obligatorio, probado). Las capas de SD-02 se dibujan como relleno de polígono por zona del espacio, coloreado por la banda (`MapBand {from, to, level}`) en la que cae el valor; cada polígono expone su valor y nivel en texto para lectores de pantalla. Las bandas por defecto las calcula el servidor (UV según la OMS, calor según el índice del servicio meteorológico de EE. UU., ocupación 0,4/0,8) y no se guardan; solo se guarda lo que el operador cambia (`space_map_layer`). El fragmento del mapa se carga de forma diferida.

## 4. Consecuencias

- **Buenas.** Cumple D-15 y SD-02; ningún valor inventado entre sensores; accesible; dentro del presupuesto.
- **Malas.** Depende de un proveedor de teselas vectoriales gratuito; proveedor, licencia y atribución están [NO VERIFICADO] y se fijan en el lote del mapa.
- **Obligaciones.** Contrato 1.5.0 (`listMapLayers`, `setMapLayer`, `resetMapLayer`); migración `V202611261010__space_map_layers_and_uploads.sql`; `docs/architecture/` (vista del frontend); presupuesto medido con `npm run budget`.

## 5. Mejor argumento en contra

«El relleno por polígonos no parece un mapa de calor». Respuesta: el producto muestra mediciones de sensores puntuales por zona; interpolar sugiere una precisión que no existe. El color por banda comunica el nivel con honestidad y se puede leer sin ver el color.

## 6. Condición de cambio

Reabrir si el proveedor vectorial deja de ser gratuito o impone límites incompatibles, si el fragmento del mapa supera el presupuesto de DLT-040 (MEDIDO con `npm run budget`) o si se pide un mapa de interpolación como requisito nuevo.

## 7. Verificación

- Prueba de componente: con la capa vectorial fallida se dibuja el respaldo ráster.
- Prueba de contrato: `setMapLayer` rechaza bandas solapadas o desordenadas (422) y versión vencida (409).
- `npm run build && npm run budget`: `/panel` ≤ 135 kB de JS.
- Prueba de accesibilidad del mapa (valor y nivel en texto por zona); evidencia prevista EV-### de la compuerta F2.
