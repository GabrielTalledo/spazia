---
status: "proposed"
date: 2026-11-30
decision-makers: arquitecto de Spazia
consulted: dev-core, dev-web
informed: tesista
---

# ADR-0030 · Open-Meteo como fuente del pronóstico del tiempo opcional por espacio

Registra la fuente del pronóstico que ven las personas en la ficha, el mapa, los consejos y la respuesta «¿Conviene ir ahora?». Toca FE-49 (uso previo de la misma fuente para el contraste del índice UV, DLT-050), RNF-11 y DLT-056.

## 1. Contexto

Se pide un pronóstico por hora (lluvia, temperatura, viento y código de tiempo) opcional por espacio, a partir de sus coordenadas, sin que la plataforma dependa de él: si la fuente falla, las vistas se degradan sin errores. La plataforma ya consulta Open-Meteo como respaldo rotulado del índice UV (`docs/guide/modules/reporting.md`, F5). Restricciones: costo nulo o dentro del límite mensual (RNF-11), sin secretos nuevos si es posible y licencia que permita mostrar los datos citando la fuente.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A. Open-Meteo | API HTTP `https://api.open-meteo.com/v1/forecast` | Sin clave; variables horarias y códigos de tiempo de la OMM; datos bajo CC BY 4.0 | Uso gratuito solo no comercial y con límites; el operador puede bloquear sin aviso; no es fuente oficial |
| B. SENAMHI | Servicio meteorológico nacional del Perú | Fuente oficial | No se halló un servicio legible por máquina para el índice UV (`docs/research/F5-fuentes.md`); datos y términos del pronóstico [NO VERIFICADO] |
| C. OpenWeather | Servicio comercial con plan gratuito | Servicio ampliamente documentado | Requiere clave; cláusula de uso comercial y límites vigentes [NO VERIFICADO] |
| D. No mostrar pronóstico | Solo medición propia | Sin dependencia externa | No responde a la pregunta de las próximas horas |

## 3. Decisión

Se usa Open-Meteo (opción A), detrás del puerto `ForecastSource` del módulo `space`, desactivado por omisión y configurable por espacio. Gana por no requerir clave, entregar las variables pedidas y mantener la coherencia con el uso previo. Cambios: tabla `space_weather_setting`, tres operaciones en `contracts/openapi/spazia-api.openapi.yaml` y la interfaz `SpaceWeatherQuery`.

Condiciones consultadas el 2026-11-30 (https://open-meteo.com/en/terms): "You may only use the free API services for non-commercial purposes." Límites: menos de 10 000 llamadas por día, 5 000 por hora y 600 por minuto, por dirección IP y aplicación. Parámetros: https://open-meteo.com/en/docs. Atribución mostrada: «Datos: Open-Meteo.com (CC BY 4.0)»; el texto oficial de atribución es [NO VERIFICADO].

## 4. Consecuencias

- **Buenas.** Sin secretos ni costo por llamada en el uso no comercial; falla aislada; la fuente se puede cambiar con otro adaptador.
- **Malas.** Un uso comercial exige un plan de pago u otra fuente. La caché es de cada instancia. Consumo CALCULADO: con caché de 45 min, una posición con unas mismas unidades genera como máximo 32 llamadas por día y por instancia si la fuente responde; con la fuente caída y pedidos continuos, el reintento cada 5 min eleva el máximo a 288. El límite diario admitiría 312 posiciones activas por instancia en el primer caso (CALCULADO: 10 000 / 32, parte entera).
- **Obligaciones.** Mostrar la atribución, enviar solo la posición redondeada a dos decimales, unidades y variables, y declarar que el dato es un pronóstico y no una medición.

## 5. Mejor argumento en contra

Una fuente no oficial y gratuita puede cortar el servicio o diferir del pronóstico nacional. Respuesta: el pronóstico es informativo, opcional y se omite sin error; ninguna alerta ni reserva depende de él. La precisión local no se ha medido [NO VERIFICADO].

## 6. Condición de cambio

Reabrir si el uso pasa a ser comercial, si se supera la mitad del límite diario, si las condiciones cambian o si SENAMHI publica un servicio legible por máquina. La reabre el arquitecto y decide el tesista.

## 7. Verificación

`WeatherServiceTest` (activación por cubierta y comportamiento de la fuente) y `ModuleBoundariesTest`. La llamada real desde la nube queda prevista en la evidencia EV-142; hasta registrarla, [NO VERIFICADO].
