// Textos de la auditoría: se registran con `registerMessages` al cargar la vista (catálogo único, i18n/index.ts).
export const auditMessages = {
  "audit.title": "Auditoría",
  "audit.hint": "Quién hizo qué y cuándo. El historial solo se consulta: nadie puede editarlo ni borrarlo.",
  "audit.filters": "Filtros de auditoría",
  "audit.who": "Persona",
  "audit.anyone": "Cualquier persona",
  "audit.action": "Acción",
  "audit.anyAction": "Cualquier acción",
  "audit.space": "Espacio",
  "audit.anySpace": "Todos los espacios",
  "audit.from": "Desde",
  "audit.to": "Hasta",
  "audit.search": "Buscar",
  "audit.clear": "Limpiar filtros",
  "audit.dateOrder": "La fecha inicial no puede ser posterior a la final.",
  "audit.col.when": "Fecha y hora",
  "audit.col.who": "Persona",
  "audit.col.action": "Acción",
  "audit.col.space": "Espacio",
  "audit.col.reason": "Motivo",
  "audit.list": "Historial de acciones",
  "audit.times": "×{n}",
  "audit.count": "{n|acción cargada|acciones cargadas}",
  "audit.loadMore": "Cargar más",
  "audit.system": "La plataforma",
  "audit.deletedPerson": "Cuenta eliminada",
  "audit.noSpace": "—",
  "audit.empty": "No hay acciones con estos filtros",
  "audit.emptyHint": "Intenta con otro rango de fechas o quita algún filtro.",
  "audit.emptyAll": "Todavía no hay acciones registradas",
  "audit.emptyAllHint": "Las acciones de la administración aparecerán aquí a medida que ocurran.",
  "audit.error": "No pudimos cargar la auditoría",

  "audit.act.other": "Otra acción",
  "audit.act.alert_rule.created": "Creó una regla de alerta", // permitido-termino: clave de catálogo
  "audit.act.alert_rule.updated": "Cambió una regla de alerta", // permitido-termino: clave de catálogo
  "audit.act.backup_drill.recorded": "Registró un ensayo de restauración", // permitido-termino: clave de catálogo
  "audit.act.backup_drill.updated": "Actualizó un ensayo de restauración", // permitido-termino: clave de catálogo
  "audit.act.node.onboarding": "Dio de alta un nodo",
  "audit.act.node.quarantine": "Puso un nodo en cuarentena",
  "audit.act.node.release": "Sacó un nodo de cuarentena",
  "audit.act.report.requested": "Pidió un reporte",
  "audit.act.booking_policy.set": "Cambió las reglas de reserva", // permitido-termino: clave de catálogo
  "audit.act.closure.cancel": "Canceló un cierre del espacio",
  "audit.act.closure.create": "Creó un cierre del espacio",
  "audit.act.identity.access.denied": "Se negó un ingreso",
  "audit.act.identity.account.anonymized": "Se dio de baja una cuenta y se borraron sus datos",
  "audit.act.identity.admin.seeded": "Se creó la cuenta administradora inicial",
  "audit.act.identity.allowed_domain.added": "Autorizó un dominio de correo", // permitido-termino: clave de catálogo
  "audit.act.identity.allowed_domain.removed": "Quitó un dominio de correo", // permitido-termino: clave de catálogo
  "audit.act.identity.allowed_email.added": "Autorizó un correo", // permitido-termino: clave de catálogo
  "audit.act.identity.allowed_email.removed": "Quitó un correo autorizado", // permitido-termino: clave de catálogo
  "audit.act.identity.assignments.set": "Cambió los espacios de un operador",
  "audit.act.identity.data.exported": "Descargó sus datos personales",
  "audit.act.identity.profile.rectified": "Corrigió su nombre a mostrar",
  "audit.act.identity.test_session.issued": "Abrió una sesión de verificación", // permitido-termino: clave de catálogo
  "audit.act.identity.totp.locked": "Se bloqueó el segundo factor por intentos fallidos",
  "audit.act.identity.totp.recovery_used": "Usó un código de recuperación", // permitido-termino: clave de catálogo
  "audit.act.identity.user.created": "Creó una cuenta",
  "audit.act.identity.user.pending": "Una cuenta quedó en revisión",
  "audit.act.identity.user.updated": "Cambió el rol o el estado de una cuenta",
  "audit.act.map_layer.reset": "Restableció las capas del mapa", // permitido-termino: clave de catálogo
  "audit.act.map_layer.set": "Cambió las capas del mapa", // permitido-termino: clave de catálogo
  "audit.act.node.cut": "Se cortó la conexión de un nodo",
  "audit.act.operations.retention.purged": "Se borraron los datos que cumplieron su plazo de conservación",
  "audit.act.photo.confirm": "Subió una foto del espacio",
  "audit.act.photo.delete": "Borró una foto del espacio",
  "audit.act.reservation.cancel": "Canceló una reserva",
  "audit.act.reservation.check_in": "Registró una llegada", // permitido-termino: clave de catálogo
  "audit.act.space.boundary": "Cambió el contorno de un espacio",
  "audit.act.space.create": "Creó un espacio",
  "audit.act.space.update": "Editó un espacio",
  "audit.act.zone.version": "Cambió las zonas de un espacio",
};
