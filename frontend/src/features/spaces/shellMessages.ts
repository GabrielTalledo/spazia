// Textos de espacios que usan el selector de la cabecera y el panel (paquete inicial, FE-96); el resto se carga con cada vista.
export const spacesShellMessages = {
  "spaces.all": "Todos",
  "spaces.panel.errorNetwork": "Sin conexión con el servidor.",
  "spaces.panel.errorServer": "El servidor respondió con un error.",
  "spaces.panel.conditionsError": "No pudimos leer las condiciones de ahora",
  "spaces.occ.cause.nodeOffline": "El nodo está sin conexión.",
  "spaces.occ.cause.noCount": "El conteo aún no llega desde el nodo.",
  "spaces.occ.cause.stale": "El último conteo venció.",
  "spaces.chart.bands": "Fondo: rangos de {reference}",
  "spaces.chart.bandsCustom": "Fondo: rangos propios del espacio",
} satisfies Record<string, string>;
