# Crítica de interfaz · LOTE-F6-01 (pulido), despliegue en la nube del 2026-11-30

Entrada: `docs/evidence/figs_f6/` (60 capturas de prod; tema claro). Capturas leídas: 16 (user_panel 390/1366/1920, user_bookings_1366, user_notices 390/1920, user_map_1366, operator_ops_board_1366, operator_ops_devices 390/1920, admin_admin_costs_1366, admin_admin_fleet_1920 y los cuatro `fondo_*_1920`).
Rúbrica de `.dev/fabrica/politicas/interfaz.md`: escala de 1 a 4; para aprobar hace falta ≥ 3 en cada criterio. Las capturas «1366» miden 1366 × 768.
Límites: no hay capturas en oscuro, así que el tema oscuro queda [NO VERIFICADO]. Las capturas son estáticas: *hover* y movimiento quedan [NO VERIFICADO], e I se puntúa por los estados de foco que se ven. Las cifras de vacío son ESTIMADAS a ojo.

## Notas
| Criterio | Nota | Motivo |
|---|---|---|
| Jerarquía | 3 | El panel y el tablero ponen arriba lo importante. En costos, «Nodos en línea: Sin dato» contradice a la flota. |
| Densidad útil | 2 | Dispositivos del operador (1920) ≈ 75 % vacío; avisos y panel a 1920 > 15 %. |
| Estilo dashboard | 2 | A 1366, «Sobre el espacio» queda encima de «Franjas libres hoy». A 1920 hay un hueco de ≈ 170 px y módulos vacíos estirados. |
| Coherencia | 3 | Tokens estables. Las filas antiguas de avisos no muestran el espacio. |
| Ruido visual | 3 | Por defecto no hay adornos. Los fondos son opcionales (CAMBIO-013) y discretos. |
| Legibilidad | 3 | Los tamaños y el contraste en claro cumplen el mínimo. El oscuro queda sin verificar. |
| Estados | 3 | «Sin dato» y los vacíos están diseñados. Las *sparklines* de 2 o 3 puntos parecen trazos sueltos. |
| Interacción y movimiento | 3 | Se ven el anillo de foco y la selección. El resto queda [NO VERIFICADO]. |
| Calidad pareja | 2 | Los dispositivos del operador están muy por debajo de la flota del administrador. Avisos a 1920 se ve sin terminar. |
| Lenguaje | 2 | Residuo de prueba «Cambio de horario 98400». En el mapa, el horario dice «00:00–00:00» todos los días. |

**Media: 2,6 sobre 4.** La política no tiene escala de 5 y la aprobación exige ≥ 3 en cada criterio.

## Observaciones del encargo
- «Cómo te avisamos» comprimida junto a su botón (user_notices_1920): **CONFIRMADA**. El texto se parte en líneas de ≈ 12 caracteres al lado de «Ir a Perfil y preferencias», y el detalle del aviso es una franja de 40 px con ≈ 60 % de vacío debajo.
- Aviso «Cambio de horario 98400» (user_notices_1920, grupo «Ayer»): **CONFIRMADO**. Es un residuo del arnés en prod.

## Hallazgos por severidad (0 a 4)
1. **[3] Módulos superpuestos** (user_panel_1366). «Sobre el espacio» tapa la segunda fila de franjas. Arreglo: dos columnas independientes (principal y lateral en `flex-col` con `gap-3`), sin posicionamiento absoluto ni alturas fijas. Verificar a 1366 y 1920.
2. **[3] Residuo del arnés en prod** (user_notices_1920). Arreglo: borrar el aviso en prod; que el arnés use títulos realistas sin sufijo y limpie lo que crea.
3. **[3] Costos incoherentes** (admin_admin_costs_1366). «Nodos en línea: Sin dato» aparece mientras la flota muestra 2 en línea. «Inteligencia artificial USD 1.31» iguala a «Otros servicios USD 1.31» y al total. Arreglo: tomar «Nodos en línea» de la misma fuente que la flota y poner la IA en su propia fila de «Gasto por servicio».
4. **[3] Hueco y módulos vacíos estirados** (user_panel_1920). Arreglo: la columna lateral no fija el alto de la fila. Unir «Ocupación» e «Historial de ocupación» en un solo módulo cuando no hay conteos, con un vacío compacto de ≈ 120 px.
5. **[2] Avisos a 1920** (user_notices_1920). Arreglo: columna lateral de 360 px con el detalle fijo a todo el alto y «Cómo te avisamos» debajo, con el botón bajo el texto. Mostrar el espacio en todas las filas.
6. **[2] Dispositivos del operador vacío** (operator_ops_devices_1920). Arreglo: añadir «Salud por espacio» y los últimos cambios de conexión (como en la flota). Ocultar «Configuración» si todas las filas dicen «Sin datos» y explicar «Por aplicar —».
7. **[2] Horario «00:00–00:00» y mapa vacío** (user_map_1366). Arreglo: escribir «Abierto todo el día». Sin contorno, usar el respaldo ráster con la ubicación aproximada y reducir el recuadro para que la ficha y las fotos ocupen el resto.
8. **[2] Gráfico de 24 h** (user_panel_1366/1920). «Mín 23 · Máx 25» no cuadra con el eje 24–24,2. Arreglo: redondear el resumen con 1 decimal, incluir el mínimo y el máximo en el dominio del eje, y mostrar «Pocas lecturas» en lugar de la *sparkline* cuando haya menos de 4 puntos.
9. **[2] El panel no cabe a 1366 × 768**: «Consejos para ahora» queda cortado. Se resuelve junto con el punto 1.
10. **[1] Falta evidencia en oscuro**: repetir las capturas en oscuro (al menos panel, avisos y costos).
11. **[1] Política desactualizada**: la línea de prohibidos de `interfaz.md` aún veta los halos, que CAMBIO-013 admite como fondo opcional. Actualizarla por `/mejorar-fabrica`.

A 390 px no hay desbordamiento horizontal (panel, avisos, dispositivos). Los cuatro fondos dejan legible el contenido y no compiten con él. El tablero de tareas y la flota del administrador están al nivel esperado.

## Decisión
**No aprobada.** Densidad útil, estilo dashboard, calidad pareja y lenguaje quedan en 2. Hay que cerrar los hallazgos 1 a 4 y repetir la crítica con capturas en claro y oscuro.
