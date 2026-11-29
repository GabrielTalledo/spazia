// Textos de la campana de avisos: van en el paquete inicial con la cabecera; el resto del catálogo de
// notificaciones (messages.ts) se carga con sus vistas (presupuesto del paquete).
export const bellMessages = {
  "notif.bell.label": "Avisos: {n} sin leer",
  "notif.bell.none": "Avisos: todo leído",
  "notif.bell.more": "{n}+",
} satisfies Record<string, string>;
