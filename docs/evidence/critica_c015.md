# Re-crítica de interfaz · CAMBIO-015 (commit 2252a33), prod, 2026-11-30

Entrada: 12 capturas de prod en tema claro (390, 1366 y 1920 px). El tema oscuro queda [NO VERIFICADO]. Las cifras de vacío son ESTIMADAS a ojo sobre la captura. Rúbrica: `.dev/fabrica/politicas/interfaz.md`, escala de 1 a 4. Para aprobar se necesita ≥ 3 en cada criterio.

## 1. Notas
| Criterio | Nota | Motivo |
|---|---|---|
| Jerarquía | 3 | Los indicadores y el gráfico van arriba. En costos, «Nodos en línea 2 de 5» ya cuadra con la flota. |
| Densidad útil | 2 | Mapa a 1920 ≈ 70 % vacío. Dispositivos del operador a 1920 ≈ 55 % vacío bajo los módulos. En el panel a 1920, la columna lateral deja ≈ 25 % de la rejilla vacía. |
| Estilo dashboard | 2 | Ya no hay módulos superpuestos. El panel sigue sin caber a 1366 × 768, porque «Consejos para ahora» queda cortado. A 1920 el gráfico se estira a ≈ 520 px de alto con dos tramos. |
| Coherencia | 3 | Los tokens y las tablas son estables entre roles. Las filas antiguas de avisos siguen sin mostrar el espacio. |
| Ruido visual | 3 | No hay adornos. Las insignias de estado son discretas. |
| Legibilidad | 3 | Las cifras tabulares, los tamaños y el contraste en claro cumplen. |
| Estados | 3 | «Sin dato», «Pocas lecturas» y los vacíos están diseñados. Las *sparklines* de los indicadores del panel siguen siendo trazos sueltos. |
| Interacción y movimiento | 3 | Se ven el foco, la selección y el día activo. El movimiento queda [NO VERIFICADO] en capturas fijas. |
| Calidad pareja | 3 | Los dispositivos del operador ya se parecen a la flota. El mapa sin contorno sigue por debajo del resto. |
| Lenguaje | 2 | El residuo «Cambio de horario 98400» sigue en prod. Lo demás está en lenguaje de persona. |

## 2. Media
**2,7 sobre 4** (CALCULADO: 27 / 10). La anterior era 2,6.

## 3. Estado de los hallazgos de `critica_f6.md`
1. Módulos superpuestos: **resuelto** (user_panel_1366).
2. Residuo del arnés: **abierto**. «Cambio de horario 98400» sigue en el grupo «Ayer» (user_notices_1920).
3. Costos incoherentes: **resuelto**. «2 de 5» coincide con la flota (5 nodos, 2 en línea), y la IA tiene su propia fila en «Gasto por servicio» (admin_admin_costs_1366, admin_admin_fleet_1920).
4. Hueco y módulos estirados: **parcial**. Ocupación e historial ya están unidos en un vacío compacto. Persiste el hueco bajo «Consejos» y el gráfico estirado (user_panel_1920).
5. Avisos a 1920: **parcial**. El detalle ya ocupa todo el alto y «Cómo te avisamos» va debajo con su botón. Las filas anteriores a las 08:12 siguen sin espacio (user_notices_1920).
6. Dispositivos del operador: **resuelto**. Tiene «Salud por espacio» y «Últimas conexiones», y «Por aplicar —» lleva su explicación. Queda ≈ 55 % de vacío, que entra en Densidad (operator_ops_devices_1920).
7. Horario y mapa vacío: **parcial**. Ya dice «Abierto todo el día». No hay respaldo ráster, y la ficha y las fotos no ocupan el resto (user_map_1366, user_map_1920).
8. Gráfico de 24 h: **parcial**. El resumen va con 1 decimal y el eje 23–25 incluye el mínimo y el máximo. Las *sparklines* de 2 o 3 puntos siguen sin «Pocas lecturas» (user_panel_1366).
9. El panel no cabe a 1366 × 768: **abierto**. «Consejos para ahora» queda cortado (user_panel_1366).

## 4. Hallazgos nuevos (severidad 0 a 4)
1. **[2] «Sobre el espacio» más angosto que su columna** (user_panel_1366). Mide ≈ 260 px de 386 y no se alinea con Mapa, Franjas y Consejos. Arreglo: `w-full` en todos los módulos de la columna lateral.
2. **[2] Gráfico de 24 h estirado a 1920** (user_panel_1920). Arreglo: darle un alto fijo de 280 a 320 px. Subir «Ocupación» bajo el gráfico para que el panel cierre sin hueco. Pasar «Consejos» a la columna de «Mapa» si sobra alto.
3. **[2] Capas del mapa activas sin mapa** (user_map_1920). «Ocupación», «Temperatura», «Humedad» e «Índice UV» parecen operables sin contorno. Arreglo: deshabilitarlas con su motivo o mostrar el respaldo ráster con la ubicación aproximada.
4. **[1] Panel a 390: el vacío va antes que el dato** (user_panel_390). «Ocupación: Sin dato» queda encima de la temperatura. Arreglo: si no hay conteo, bajar el módulo después del gráfico.
5. **[1] Reservas a 1920: las franjas pasadas ocupan media rejilla** (user_bookings_1920). Son 15 de 24 franjas con «Ya pasó». Arreglo: agruparlas en «15 franjas pasadas» plegable y dejar las libres arriba.
6. **[1] Detalle de indicadores redundante** (operator_ops_stats_1920). «Elige un indicador» aparece dos veces. El buscador no tiene rótulo visible ni texto de ayuda. Arreglo: un solo título y el texto «Buscar indicador» con `aria-label`.

## 5. Decisión
**No aprobada.** Densidad útil, estilo dashboard y lenguaje siguen en 2. Para aprobar hay que:
- borrar el residuo 98400;
- hacer que el panel quepa a 1366 × 768 (alto del gráfico y módulo lateral a todo el ancho);
- reducir el vacío del mapa y del panel a 1920.

Después, repetir la crítica en claro y en oscuro.
