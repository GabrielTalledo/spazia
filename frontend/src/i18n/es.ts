// Catálogo único de textos visibles en español: claves en inglés, valores en español, listo para traducir.
// Ningún componente lleva texto propio; `tools/policy/ui-paths.txt` aplica aquí los términos vetados de `ui-terms.txt`.
export const es = {
  "app.name": "Spazia",
  "app.title": "Spazia · Condiciones de tus espacios al aire libre",

  "group.main": "Principal",
  "group.operations": "Operación",
  "group.admin": "Administración",
  "group.account": "Cuenta",

  "route.home": "Inicio",
  "route.panel": "Panel",
  "route.map": "Mapa",
  "route.bookings": "Reservas",
  "route.assistant": "Asistente",
  "route.notices": "Avisos",
  "route.alerts": "Alertas y reglas",
  "route.stats": "Estadísticas y reportes",
  "route.comms": "Comunicaciones",
  "route.tasks": "Tareas",
  "route.devices": "Dispositivos",
  "route.detection": "Detección",
  "route.logs": "Registros",
  "route.users": "Usuarios y roles",
  "route.spaces": "Espacios",
  "route.nodes": "Nodos y flota",
  "route.models": "Modelos",
  "route.ai": "IA",
  "route.api": "API y webhooks",
  "route.audit": "Auditoría",
  "route.costs": "Costos y observabilidad",
  "route.backup": "Respaldo",
  "route.profile": "Perfil y preferencias",
  "route.login": "Ingreso",

  "role.user": "Usuario",
  "role.operator": "Operador",
  "role.admin": "Administrador",

  "shell.skipToContent": "Ir al contenido",
  "shell.mainNav": "Navegación principal",
  "shell.openMenu": "Abrir el menú",
  "shell.closeMenu": "Cerrar el menú",
  "shell.collapseSidebar": "Plegar la barra lateral",
  "shell.expandSidebar": "Desplegar la barra lateral",
  "shell.person": "Cuenta de {name}",
  "shell.offline": "Sin conexión. Los datos conservan la edad de su última lectura.",
  "shell.online": "Conectado",

  "state.loading": "Cargando…",
  "state.errorTitle": "No pudimos cargar tus datos",
  "state.errorHint": "Revisa tu conexión e inténtalo de nuevo.",
  "state.retry": "Reintentar",
  "state.backToPanel": "Ir al panel",
  "state.notAllowed": "Esta sección no está disponible para tu rol",
  "state.notAllowedHint": "Si la necesitas, pide acceso a un administrador.",
  "state.notReady": "Esta sección se está preparando",
  "state.notReadyHint": "Todavía no hay nada que mostrar aquí.",
  "state.notFound": "No encontramos esta página",
  "state.notFoundHint": "Revisa la dirección o vuelve al panel.",

  "panel.title": "Panel",
  "panel.emptyTitle": "Todavía no hay datos de un espacio",
  "panel.emptyHint":
    "Cuando un espacio tenga un nodo conectado, aquí verás su condición, su ocupación y las alertas abiertas.",

  "login.title": "Ingreso",
  "login.unavailableTitle": "El ingreso todavía no está disponible",
  "login.unavailableHint": "Vuelve a intentarlo en unos minutos.",
} as const;

export type MessageKey = keyof typeof es;
